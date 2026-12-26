import test from "node:test";
import assert from "node:assert/strict";
import {
  clampScale,
  clientToWorld,
  contentBounds,
  fitToViewport,
  minimapMapping,
  minimapToWorld,
  panViewport,
  viewportCenteredOn,
  worldToScreen,
  zoomAtPoint,
} from "../lib/process-viewport.ts";

test("zoomAtPoint keeps the world point under the cursor anchor fixed", () => {
  const vp = { scale: 1, x: 20, y: 10 };
  const anchor = { x: 300, y: 200 };
  const worldBefore = clientToWorld(anchor.x + 50, anchor.y + 60, vp, { left: 50, top: 60 });
  const next = zoomAtPoint(vp, 1.5, anchor);
  const worldAfter = clientToWorld(anchor.x + 50, anchor.y + 60, next, { left: 50, top: 60 });
  assert.ok(Math.abs(worldBefore.x - worldAfter.x) < 1e-9);
  assert.ok(Math.abs(worldBefore.y - worldAfter.y) < 1e-9);
});

test("screenToWorld / worldToScreen round-trip under pan and non-unit zoom", () => {
  const vp = { scale: 1.25, x: -140, y: 75 };
  const origin = { left: 120, top: 80 };
  const world = { x: 412, y: 233 };
  const screenRelative = worldToScreen(world, vp);
  const back = clientToWorld(screenRelative.x + origin.left, screenRelative.y + origin.top, vp, origin);
  assert.ok(Math.abs(back.x - world.x) < 1e-9);
  assert.ok(Math.abs(back.y - world.y) < 1e-9);
  assert.equal(clampScale(5), 2);
  assert.equal(clampScale(0.05), 0.1);
});

test("fitToViewport centers content with padding and never exceeds maxScale", () => {
  const bounds = { x: 100, y: 50, width: 400, height: 200 };
  const vp = fitToViewport(bounds, 1000, 600, { padding: 50, maxScale: 1.5 });
  assert.equal(vp.scale, 1.5);
  const center = worldToScreen({ x: bounds.x + bounds.width / 2, y: bounds.y + bounds.height / 2 }, vp);
  assert.ok(Math.abs(center.x - 500) < 0.5);
  assert.ok(Math.abs(center.y - 300) < 0.5);

  const wide = fitToViewport({ x: 0, y: 0, width: 1800, height: 300 }, 900, 500, { padding: 30 });
  assert.ok(wide.scale <= 0.47 && wide.scale >= 0.25);
});

test("pan and viewportCenteredOn move viewport predictably", () => {
  const moved = panViewport({ scale: 1, x: 0, y: 0 }, -40, 30);
  assert.deepEqual(moved, { scale: 1, x: -40, y: 30 });
  const centered = viewportCenteredOn({ x: 400, y: 200 }, moved, 1000, 600);
  assert.deepEqual(worldToScreen({ x: 400, y: 200 }, centered), { x: 500, y: 300 });
});

test("minimapMapping round-trips world coordinates into minimap and back", () => {
  const bounds = contentBounds({ a: { x: 30, y: 50 }, b: { x: 400, y: 260 } }, 166, 56);
  const mapping = minimapMapping(bounds, 184, 112, 8);
  const worldPoint = { x: 210, y: 120 };
  const miniPoint = { x: mapping.offsetX + worldPoint.x * mapping.scale, y: mapping.offsetY + worldPoint.y * mapping.scale };
  assert.ok(miniPoint.x >= 0 && miniPoint.x <= 184);
  assert.ok(miniPoint.y >= 0 && miniPoint.y <= 112);
  const back = minimapToWorld(miniPoint, mapping);
  assert.ok(Math.abs(back.x - worldPoint.x) < 1e-6);
  assert.ok(Math.abs(back.y - worldPoint.y) < 1e-6);
});
