import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";

const source = readFileSync(new URL("../app/src/main/assets/pdf/bootstrap.js", import.meta.url), "utf8");

function start({ modules, promises, maps }) {
    const messages = [];
    const scripts = [];
    const handlers = {};
    const script = {
        ...(modules ? { noModule: false } : {}),
        addEventListener: (name, handler) => { handlers[name] = handler; }
    };
    runInNewContext(source, {
        window: { archivePdfAndroid: { postMessage: message => messages.push(JSON.parse(message).type) } },
        Promise: promises ? { withResolvers() {} } : {},
        Map: { prototype: maps ? { getOrInsertComputed() {} } : {} },
        document: {
            createElement: () => script,
            head: { appendChild: element => scripts.push(element) }
        }
    });
    return { messages, scripts, handlers };
}

for (const missing of ["modules", "promises", "maps"]) {
    const old = start({ modules: true, promises: true, maps: true, [missing]: false });
    assert.deepEqual(old.messages, ["unsupported"]);
    assert.equal(old.scripts.length, 0);
}
const modern = start({ modules: true, promises: true, maps: true });
assert.equal(modern.scripts[0].src, "reader.mjs");
assert.deepEqual(modern.messages, []);
modern.handlers.error();
assert.deepEqual(modern.messages, ["unsupported"]);
console.log("PDF bootstrap checks passed");
