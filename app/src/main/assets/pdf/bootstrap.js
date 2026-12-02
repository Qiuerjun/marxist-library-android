"use strict";

// This entry point must also run on WebViews that cannot parse the PDF.js modules.
(function () {
    function unavailable() {
        var bridge = window.archivePdfAndroid;
        if (bridge) bridge.postMessage(JSON.stringify({ type: "unsupported" }));
    }

    var script = document.createElement("script");
    if (!("noModule" in script) || typeof Promise === "undefined" ||
        typeof Promise.withResolvers !== "function" ||
        typeof Map === "undefined" || typeof Map.prototype.getOrInsertComputed !== "function") {
        unavailable();
        return;
    }
    script.type = "module";
    script.src = "reader.mjs";
    script.addEventListener("error", unavailable);
    document.head.appendChild(script);
}());
