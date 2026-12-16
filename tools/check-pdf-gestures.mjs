import assert from "node:assert/strict";
import { connectGestures } from "../app/src/main/assets/pdf/gestures.mjs";

const handlers = {};
const turns = [];
let canTurn = true;
let selected = false;
let offset = 0;
let committed = false;
globalThis.window = { getSelection: () => ({ isCollapsed: !selected }) };
connectGestures({
    addEventListener: (name, handler) => { handlers[name] = handler; },
    getBoundingClientRect: () => ({ left: 0, right: 360, width: 360 })
}, {
    step: delta => turns.push(delta),
    canTurn: () => canTurn,
    edgeTap: () => true,
    scale: () => 1,
    drag: dx => { offset = dx; },
    release: turn => { committed = turn; offset = 0; }
});

function touch(name, x, y = 200) {
    const point = { clientX: x, clientY: y };
    handlers[name]({
        target: { closest: () => null },
        touches: name === "touchend" ? [] : [point],
        changedTouches: [point]
    });
}

touch("touchstart", 220);
touch("touchmove", 100);
assert.equal(offset, -120);
touch("touchend", 80);
assert.ok(committed);
assert.equal(offset, 0);
assert.deepEqual(turns, [1]);

touch("touchstart", 150);
touch("touchmove", 168);
touch("touchend", 168);
assert.ok(!committed);
assert.equal(offset, 0);
touch("touchstart", 160);
touch("touchmove", 270);
touch("touchcancel", 270);
assert.equal(offset, 0);
touch("touchstart", 160);
touch("touchmove", 245, 400);
touch("touchend", 245, 400);
for (const mode of ["zoom", "selection"]) {
    canTurn = mode !== "zoom";
    selected = mode === "selection";
    touch("touchstart", 140);
    touch("touchmove", 260);
    assert.equal(offset, 0);
    touch("touchend", 260);
}
selected = false;
touch("touchstart", 12);
touch("touchend", 12);
assert.deepEqual(turns, [1, -1]);
console.log("PDF gesture checks passed");
