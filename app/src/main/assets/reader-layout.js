/* Apply reader typography while preserving the source's indentation and table layout. */
(function () {
    'use strict';

    var prose = /^[\u3400-\u9fff\uf900-\ufaff“‘《〈（【［\[].{19}/;
    var originalIndent = /^[\t\r\n ]*(?:\u3000{2,}|\u00a0{4,})/;
    var skip = 'blockquote, li, dd, aside, .source-credit, [role="doc-footnote"], [role="doc-endnote"], [align="center"], [align="right"]';

    document.querySelectorAll('table').forEach(function (table) {
        var row = table.rows.length === 1 ? table.rows[0] : null;
        var cell = row && row.cells.length === 1 ? row.cells[0] : null;
        if (cell && cell.tagName === 'TD' && cell.textContent.length > 500 &&
            cell.querySelector('h1,h2,h3,h4,h5,h6')) table.setAttribute('data-reader-layout-table', '');
    });

    function withinReadingFlow(node) {
        var table = node.closest('table');
        return !node.closest(skip) && (!table || table.hasAttribute('data-reader-layout-table'));
    }

    document.querySelectorAll('p').forEach(function (paragraph) {
        if (!withinReadingFlow(paragraph) || paragraph.querySelector('br, img')) return;
        var walker = document.createTreeWalker(paragraph, NodeFilter.SHOW_TEXT);
        var first = walker.nextNode();
        while (first && !first.nodeValue.trim()) first = walker.nextNode();
        var indent = first && originalIndent.exec(first.nodeValue);
        if (!indent && !prose.test(paragraph.textContent.replace(/\s+/g, ' ').trim())) return;
        if (indent) {
            first.splitText(indent[0].length);
            var hidden = document.createElement('span');
            hidden.className = 'reader-source-indent';
            first.parentNode.insertBefore(hidden, first);
            hidden.appendChild(first);
        }
        paragraph.setAttribute('data-reader-prose', '');
    });
}());
