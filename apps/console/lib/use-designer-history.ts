"use client";

import { useEffect, useState } from "react";
import type { Dispatch, SetStateAction } from "react";

export type DesignerHistory<T> = {
  record: (previous: T) => void;
  undo: () => void;
  redo: () => void;
  canUndo: boolean;
  canRedo: boolean;
  savedAt: string | null;
  restored: boolean;
};

/**
 * Local edit history + debounced localStorage autosave.
 * The server remains canonical: restore/autosave is only an uncommitted designer buffer.
 */
export function useDesignerHistory<T>(doc: T, setDoc: Dispatch<SetStateAction<T>>, key: string): DesignerHistory<T> {
  const [past, setPast] = useState<T[]>([]);
  const [future, setFuture] = useState<T[]>([]);
  const [savedAt, setSavedAt] = useState<string | null>(null);
  const [restored, setRestored] = useState(false);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    try {
      const raw = window.localStorage.getItem(key);
      if (raw) {
        const saved = JSON.parse(raw) as T;
        if (JSON.stringify(saved) !== JSON.stringify(doc)) { setDoc(saved); setRestored(true); }
      }
    } catch { /* corrupted local buffer is ignored; canonical server content stays */ }
    setReady(true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);

  useEffect(() => {
    if (!ready) return;
    const timer = window.setTimeout(() => {
      try { window.localStorage.setItem(key, JSON.stringify(doc)); setSavedAt(new Date().toISOString()); } catch { /* storage quota */ }
    }, 500);
    return () => window.clearTimeout(timer);
  }, [doc, key, ready]);

  const clone = (value: T): T => JSON.parse(JSON.stringify(value)) as T;
  function record(previous: T) {
    setPast((items) => [...items.slice(-29), clone(previous)]);
    setFuture([]);
  }
  function undo() {
    if (!past.length) return;
    const previous = past[past.length - 1];
    setFuture((items) => [clone(doc), ...items].slice(0, 30));
    setPast((items) => items.slice(0, -1));
    setDoc(clone(previous));
  }
  function redo() {
    if (!future.length) return;
    const next = future[0];
    setPast((items) => [...items.slice(-29), clone(doc)]);
    setFuture((items) => items.slice(1));
    setDoc(clone(next));
  }
  return { record, undo, redo, canUndo: past.length > 0, canRedo: future.length > 0, savedAt, restored };
}
