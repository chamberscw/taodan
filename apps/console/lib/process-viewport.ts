export type Point = { x: number; y: number };
export type Bounds = { x: number; y: number; width: number; height: number };
/** x/y are translation offsets in CSS pixels relative to the viewport container's top-left corner. */
export type ViewportTransform = { scale: number; x: number; y: number };

export const MIN_ZOOM = 0.1;
export const MAX_ZOOM = 2;

export function clampScale(scale: number, min = MIN_ZOOM, max = MAX_ZOOM): number {
  return Math.min(max, Math.max(min, Math.round(scale * 1000) / 1000));
}

/** Convert client (page viewport) coordinates into world coordinates on the untransformed canvas. */
export function clientToWorld(clientX: number, clientY: number, viewport: ViewportTransform, origin: { left: number; top: number }): Point {
  return {
    x: (clientX - origin.left - viewport.x) / viewport.scale,
    y: (clientY - origin.top - viewport.y) / viewport.scale,
  };
}

export function worldToScreen(world: Point, viewport: ViewportTransform): Point {
  return { x: world.x * viewport.scale + viewport.x, y: world.y * viewport.scale + viewport.y };
}

/** Zoom keeping the world point under the screen anchor stationary. Anchor is relative to viewport top-left. */
export function zoomAtPoint(viewport: ViewportTransform, requestedScale: number, anchor: Point): ViewportTransform {
  const scale = clampScale(requestedScale);
  const ratio = scale / viewport.scale;
  return {
    scale,
    x: anchor.x - (anchor.x - viewport.x) * ratio,
    y: anchor.y - (anchor.y - viewport.y) * ratio,
  };
}

export function panViewport(viewport: ViewportTransform, dx: number, dy: number): ViewportTransform {
  return { ...viewport, x: viewport.x + dx, y: viewport.y + dy };
}

export function contentBounds(
  positions: Record<string, Point>,
  nodeWidth: number,
  nodeHeight: number,
  fallbackWidth = 900,
  fallbackHeight = 540,
): Bounds {
  const points = Object.values(positions);
  if (points.length === 0) return { x: 0, y: 0, width: fallbackWidth, height: fallbackHeight };
  const minX = Math.min(...points.map((p) => p.x));
  const minY = Math.min(...points.map((p) => p.y));
  const maxX = Math.max(...points.map((p) => p.x + nodeWidth));
  const maxY = Math.max(...points.map((p) => p.y + nodeHeight));
  return { x: minX, y: minY, width: Math.max(1, maxX - minX), height: Math.max(1, maxY - minY) };
}

/** Compute a viewport transform fitting bounds centered inside a viewport container of vw×vh. */
export function fitToViewport(
  bounds: Bounds,
  vw: number,
  vh: number,
  options: { padding?: number; minScale?: number; maxScale?: number } = {},
): ViewportTransform {
  const padding = options.padding ?? 36;
  const maxScale = options.maxScale ?? 1.25;
  const minScale = options.minScale ?? 0.1;
  const availableW = Math.max(40, vw - padding * 2);
  const availableH = Math.max(40, vh - padding * 2);
  const rawScale = Math.min(availableW / Math.max(1, bounds.width), availableH / Math.max(1, bounds.height));
  const scale = Math.min(maxScale, Math.max(minScale, rawScale));
  return {
    scale: Math.round(scale * 1000) / 1000,
    x: (vw - bounds.width * scale) / 2 - bounds.x * scale,
    y: (vh - bounds.height * scale) / 2 - bounds.y * scale,
  };
}

export function viewportCenteredOn(world: Point, viewport: ViewportTransform, vw: number, vh: number): ViewportTransform {
  return { scale: viewport.scale, x: vw / 2 - world.x * viewport.scale, y: vh / 2 - world.y * viewport.scale };
}

export function mergeBounds(a: Bounds, b: Bounds): Bounds {
  const x = Math.min(a.x, b.x);
  const y = Math.min(a.y, b.y);
  return { x, y, width: Math.max(a.x + a.width, b.x + b.width) - x, height: Math.max(a.y + a.height, b.y + b.height) - y };
}

/** Uniform mapping from world bounds into a minimap of mapWidth×mapHeight. */
export function minimapMapping(bounds: Bounds, mapWidth: number, mapHeight: number, padding = 8) {
  const scale = Math.min((mapWidth - padding * 2) / Math.max(1, bounds.width), (mapHeight - padding * 2) / Math.max(1, bounds.height));
  const offsetX = (mapWidth - bounds.width * scale) / 2 - bounds.x * scale;
  const offsetY = (mapHeight - bounds.height * scale) / 2 - bounds.y * scale;
  return { scale, offsetX, offsetY };
}

export function minimapToWorld(pointInMap: Point, mapping: { scale: number; offsetX: number; offsetY: number }): Point {
  return { x: (pointInMap.x - mapping.offsetX) / mapping.scale, y: (pointInMap.y - mapping.offsetY) / mapping.scale };
}
