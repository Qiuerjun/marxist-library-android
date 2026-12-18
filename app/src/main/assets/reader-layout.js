/* Apply reader typography while preserving the source's indentation and table layout. */
(function () {
    'use strict';

    var prose = /^[\u3400-\u9fff\uf900-\ufaff“‘《〈（【［\[].{19}/;
    var originalIndent = /^[\t\r\n ]*(?:\u3000{2,}|\u00a0{4,})/;
    var skip = 'blockquote, li, dd, aside, .source-credit, [role="doc-footnote"], [role="doc-endnote"], [align="center"], [align="right"]';

    // Only collapse the archive breadcrumb. Some editions also use link rows for appendices.
    var trail = document.querySelector('.reader-source-links');
    if (trail && /^(中文)?马克思主义文库\s*(?:-+>|→|»|›|>)/.test(trail.textContent.trim()) &&
        trail.querySelectorAll('a[href]').length >= 2 && !trail.querySelector('[data-reading-anchor], [id], img')) {
        var details = document.createElement('details');
        var summary = document.createElement('summary');
        details.className = 'reader-trail';
        summary.textContent = '原站导航';
        trail.parentNode.insertBefore(details, trail);
        details.appendChild(summary);
        details.appendChild(trail);
    }

    // Single-cell archive tables are page wrappers, not tabular data.
    document.querySelectorAll('table').forEach(function (table) {
        var row = table.rows.length === 1 ? table.rows[0] : null;
        var cell = row && row.cells.length === 1 ? row.cells[0] : null;
        if (cell && cell.tagName === 'TD' && cell.textContent.length > 500 &&
            cell.querySelector('h1,h2,h3,h4,h5,h6')) table.setAttribute('data-reader-layout-table', '');
    });

    function formatDate(node) {
        node.classList.add('reader-date');
        var authorLink = trail.querySelectorAll('a')[1];
        if (authorLink && /^\/chinese\/(?:marx|engels|lenin|rosa-luxemburg|maozedong)\/index\.htm$/.test(authorLink.pathname)) {
            node.setAttribute('data-author', authorLink.textContent.trim());
        }
        // Date and source often share one paragraph. Preserve its ID and text offsets.
        var br = node.querySelector('br');
        if (br && br.parentNode === node && br.nextSibling && br.nextSibling.nodeType === Node.TEXT_NODE &&
            /^来源[：:]/.test(br.nextSibling.nodeValue.trim()) && !br.nextSibling.nextSibling) {
            var source = document.createElement('details');
            var date = document.createElement('summary');
            while (node.firstChild !== br) date.appendChild(node.firstChild);
            source.appendChild(date);
            source.appendChild(br.nextSibling);
            br.remove();
            node.appendChild(source);
        }
    }

    // Retain source nodes and IDs. Only classify short, unambiguous legacy title lines.
    var lead = true;
    var afterTrail = false;
    document.querySelectorAll('p, span[data-reading-anchor], h1, h2, h3, h4, .reader-trail').forEach(function (node) {
        if (node === details) {
            afterTrail = true;
            return;
        }
        if (node.closest('table:not([data-reader-layout-table]), .source-credit, .reader-trail, blockquote, li')) return;
        var text = node.textContent.trim();
        if (!text) return;
        if (/^(?:第[一二三四五六七八九十百零〇\d]+(?:[章节篇部卷]|版序言)|序言|引言|后记|前言)(?:$|[　\s、.．])/.test(text) && text.length < 50) {
            node.classList.add('reader-chapter');
            lead = false;
        } else if (lead && afterTrail && text.length < 100) {
            if (/^来源[：:]/.test(text) && !node.querySelector('a, img, [data-reading-anchor]')) {
                var edition = document.createElement('details');
                var label = document.createElement('summary');
                edition.className = 'reader-edition';
                label.textContent = '版本与出处';
                node.parentNode.insertBefore(edition, node);
                edition.appendChild(label);
                edition.appendChild(node);
            } else if (/^[（(]?\d{4}年.{0,20}$/.test(text.split(/来源[：:]/)[0].trim())) formatDate(node);
            else if (text.length < 36 && !document.querySelector('.reader-heading')) node.classList.add('reader-heading');
            else if ((node.matches('h2,h3,h4') || node.querySelector('b, strong')) && text.length < 60) node.classList.add('reader-subtitle');
            else lead = false;
        } else lead = false;
        if (node.matches('p') && /(?:——|—)\s*(?:编者|作者|译者)(?:注|按)[。.]?$/.test(text)) {
            node.classList.add('reader-note', /作者(?:注|按)[。.]?$/.test(text) ? 'reader-author' : 'reader-editor');
        }
    });

    // A few older editions print their publication record in a right-aligned one-cell table.
    // Keep the cell (including its search and bookmark anchor) and every source character intact.
    function formatPublication(heading) {
        var box = heading.nextElementSibling;
        if (box && box.tagName === 'BR') box = box.nextElementSibling;
        if (!box || !box.matches('div[align="right"]') || box.children.length !== 1) return;
        var table = box.firstElementChild;
        if (table.tagName !== 'TABLE' || table.rows.length !== 1 || table.rows[0].cells.length !== 1) return;
        var cell = table.rows[0].cells[0];
        if (cell.tagName !== 'TD' || cell.querySelector('a, img, table, details') || cell.textContent.length > 280) return;
        var line = cell.firstChild;
        if (!line || line.nodeType !== Node.TEXT_NODE || !/^.{1,18}写于\d{4}年.{0,26}$/.test(line.data.trim()) ||
            !/(?:载于|原文是|译自|译出)/.test(cell.textContent)) return;
        var publication = document.createElement('details');
        publication.className = 'reader-publication';
        var label = document.createElement('summary');
        label.textContent = line.data.trim();
        box.parentNode.insertBefore(publication, box);
        publication.appendChild(label);
        publication.appendChild(box);

        // Some transcriptions put the linked contents in a second layout table.
        var contents = publication.nextElementSibling;
        while (contents && contents.matches('hr, br')) contents = contents.nextElementSibling;
        if (contents && contents.matches('div[align="center"]') && contents.children.length === 1 &&
            contents.querySelectorAll('table td').length === 1 &&
            contents.querySelectorAll('a[href^="#"]').length >= 3 && !contents.querySelector('img, th')) {
            var links = contents.querySelectorAll('a[href]');
            // Only fold a local table of contents. Never hide commentary or links to other works.
            var local = links.length >= 3 && Array.prototype.every.call(links, function (link) {
                return /^#.+/.test(link.getAttribute('href'));
            });
            // The page itself may already be a table. Count descendants within the contents only.
            if (!local || contents.querySelectorAll('table').length !== 1 || contents.querySelector('p, blockquote, details') ||
                contents.textContent.trim().length > 480) return;
            var index = document.createElement('details');
            index.className = 'reader-contents';
            var title = document.createElement('summary');
            title.textContent = '篇内目录';
            contents.parentNode.insertBefore(index, contents);
            index.appendChild(title);
            index.appendChild(contents);
            // Put the work first. Move only anchor-free navigation past the title.
            if (details && details.parentNode === index.parentNode) {
                var separator = details.nextElementSibling;
                if (separator && separator.matches('hr') && separator.nextElementSibling === heading) {
                    separator.classList.add('reader-trail-rule');
                    var tools = document.createElement('div');
                    tools.className = 'reader-edition-tools';
                    index.parentNode.insertBefore(tools, index);
                    tools.appendChild(index);
                    tools.appendChild(details);
                }
            }
            // The archive used the Wingdings Ø bullet. Keep it in textContent for saved offsets.
            Array.prototype.forEach.call(links, function (link) {
                var prefix = /^Ø\s+(?=[一二三四五六七八九十]+$)/.exec(link.textContent);
                if (!prefix || link.childNodes.length !== 1 || link.firstChild.nodeType !== Node.TEXT_NODE) return;
                var bullet = document.createElement('span');
                bullet.className = 'reader-source-indent';
                link.firstChild.splitText(prefix[0].length);
                bullet.appendChild(link.firstChild);
                link.insertBefore(bullet, link.firstChild);
            });
        }
    }
    var heading = document.querySelector('.reader-heading');
    if (heading) formatPublication(heading);

    function withinReadingFlow(node) {
        var table = node.closest('table');
        return !node.closest(skip) && (!table || table.hasAttribute('data-reader-layout-table'));
    }

    document.querySelectorAll('p').forEach(function (paragraph) {
        if (!withinReadingFlow(paragraph) || paragraph.closest('.reader-heading, .reader-date, .reader-chapter, .reader-note, .reader-subtitle, details') ||
            paragraph.querySelector('br, img')) return;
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
