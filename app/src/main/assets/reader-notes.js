/* Identify and read footnotes in the sanitized document, including legacy named anchors. */
(function () {
    'use strict';

    var notes = [];
    var targets = [];
    var boundaries = [];
    var noteContainer = 'aside, li, dd, [role="doc-footnote"], [role="doc-endnote"]';
    var noteLabel = /^(?:[\[［〔【〖(（]\s*(?:注\s*)?[0-9０-９]+\s*[\]］〕】〗)）]|[①-⑳*†‡]+)$/;
    var superscriptLabel = /^(?:注\s*)?[0-9０-９]+$/;
    var returnLabel = /^(?:返回(?:正文|原文|注号)?|回到(?:正文|原文|注号)|back|[↑↩]+)$/i;
    var noteHeading = /^(?:(?:原文|作者|编者|译者|本章|本篇)\s*)?(?:注释|注解|尾注|校注|注)\s*[:：]?$/;
    var plainMarker = '(?:[\\[［〔【〖（(]\\s*(?:注\\s*)?[0-9０-９]{1,3}\\s*[\\]］〕】〗）)]|[①-⑳])';
    var textLimit = 7500;

    function comesBefore(first, second) {
        return Boolean(first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING);
    }

    function anchorFor(link) {
        var href = link.getAttribute('href') || '';
        if (href.charAt(0) !== '#' || href.length < 2) return null;
        var raw = href.slice(1);
        var decoded;
        try {
            decoded = decodeURIComponent(raw);
        } catch (_) {
            decoded = raw;
        }
        return document.getElementById(decoded) || document.getElementById(raw) ||
            Array.from(document.getElementsByName(decoded)).find(function (node) {
                return node.tagName === 'A';
            }) || null;
    }

    function cleanLabel(link) {
        return link.textContent.replace(/\s+/g, ' ').trim().slice(0, 60);
    }

    function explicitReference(link) {
        return link.getAttribute('role') === 'doc-noteref' ||
            (link.getAttribute('epub:type') || '').split(/\s+/).indexOf('noteref') !== -1 ||
            (link.getAttribute('rel') || '').split(/\s+/).indexOf('footnote') !== -1;
    }

    function isReturnLink(link, note) {
        var to = anchorFor(link);
        if (!to || !comesBefore(to, note.target)) return false;
        var label = cleanLabel(link);
        return link.getAttribute('role') === 'doc-backlink' || link.getAttribute('rel') === 'backlink' ||
            returnLabel.test(label) || label === note.label;
    }

    function firstBoundary(target) {
        var nearest = null;
        boundaries.forEach(function (node) {
            if (node !== target && !target.contains(node) && comesBefore(target, node) &&
                (!nearest || comesBefore(node, nearest))) {
                nearest = node;
            }
        });
        return nearest;
    }

    function excerpt(note) {
        var target = note.target;
        var semantic = target.closest(noteContainer);
        var block = semantic || target.closest('p, blockquote, td, div, section, article') || target.parentElement;
        var stop = semantic ? null : firstBoundary(target);
        var end = block;
        // Legacy editions may continue a single note over several ordinary paragraphs.
        if (!semantic && !note.inline && block.tagName === 'P') {
            for (var index = 0; index < 12; index++) {
                var sibling = end.nextElementSibling;
                if (!sibling || sibling.tagName !== 'P' ||
                    (stop && (sibling === stop || comesBefore(stop, sibling)))) break;
                end = sibling;
                if (stop && end.contains(stop)) break;
            }
        }

        var range = document.createRange();
        range.setStartBefore(target);
        if (stop && (end.contains(stop) || comesBefore(stop, end))) {
            range.setEndBefore(stop);
        } else if (end === document.body) {
            range.setEnd(end, end.childNodes.length);
        } else {
            range.setEndAfter(end);
        }
        var fragment = range.cloneContents();
        fragment.querySelectorAll('a[href^="#"]').forEach(function (link) {
            if (isReturnLink(link, note)) link.remove();
        });
        fragment.querySelectorAll('.reader-source-indent').forEach(function (indent) { indent.remove(); });
        var walker = document.createTreeWalker(fragment, NodeFilter.SHOW_TEXT);
        var node;
        while ((node = walker.nextNode())) node.nodeValue = node.nodeValue.replace(/[\t\r\n ]+/g, ' ');
        fragment.querySelectorAll('br').forEach(function (line) { line.replaceWith('\n'); });
        fragment.querySelectorAll('p, div, li, dd, blockquote, figcaption').forEach(function (paragraph) {
            paragraph.before('\n');
            paragraph.after('\n');
        });
        var text = fragment.textContent.split('\n').map(function (line) {
            return line.replace(/[\t \u3000]+/g, ' ').trim();
        }).filter(Boolean).join('\n\n');
        if (note.label && text.indexOf(note.label) === 0) {
            text = text.slice(note.label.length).replace(/^\s+/, '');
        }
        return {
            label: note.label,
            text: text.slice(0, textLimit),
            shortened: text.length > textLimit
        };
    }

    document.querySelectorAll('a[href^="#"]').forEach(function (link) {
        if (notes.length >= 3000) return;
        var target = anchorFor(link);
        if (!target || target === link || link.contains(target)) return;
        var label = cleanLabel(link);
        var marker = noteLabel.test(label) || (link.closest('sup') && superscriptLabel.test(label));
        if (!explicitReference(link) && (!marker || !comesBefore(link, target) || target.closest('h1,h2,h3,h4,h5,h6'))) return;
        addNote(link, target, label);
    });

    function addNote(link, target, label, inline) {
        link.setAttribute('href', '/reader/note/' + notes.length);
        link.setAttribute('data-reader-footnote', '');
        link.setAttribute('aria-haspopup', 'dialog');
        link.setAttribute('aria-label', '查看原文注释 ' + label);
        target.setAttribute('data-reader-note-target', '');
        notes.push({target: target, label: label, inline: inline});
        targets.push(target);
    }

    function noteNumber(text) {
        var match = text.normalize('NFKC').match(/[0-9]{1,3}/);
        return match ? String(Number(match[0])) : '';
    }

    // Infer a reference only when a nearby, explicitly labelled notes section defines it once.
    function plainSections() {
        var definitions = new RegExp('^(' + plainMarker + '|[0-9０-９]{1,3}[.、．])\\s*');
        var sections = [];
        document.querySelectorAll('h1,h2,h3,h4,h5,h6,p,div,span[data-reading-anchor]').forEach(function (heading) {
            if (sections.length >= 100 || heading.childElementCount > 3 || heading.textContent.length > 25 ||
                !noteHeading.test(heading.textContent.trim())) return;
            var before = sections.length && sections[sections.length - 1].end;
            if (before && (before.contains(heading) || !comesBefore(before, heading))) return;
            var entries = Object.create(null);
            var blocks = [];
            var end = heading;
            var count = 0;
            var gap = 0;
            for (var block = heading.nextElementSibling; block && count < 150; block = block.nextElementSibling, count++) {
                if (block.matches('h1,h2,h3,h4,h5,h6,.source-credit') || noteHeading.test(block.textContent.trim())) break;
                if (block.matches('br,hr')) continue;
                var label = definitions.exec(block.textContent.trim());
                if (!label) {
                    if (++gap > (end === heading ? 1 : 4)) break;
                    continue;
                }
                gap = 0;
                var number = noteNumber(label[1]);
                entries[number] = number in entries ? null : block;
                blocks.push(block);
                end = block;
            }
            if (end !== heading) sections.push({heading: heading, end: end, entries: entries, blocks: blocks, before: before});
        });
        return sections;
    }

    function linkPlainNotes(sections) {
        if (!sections.length) return;
        var marker = new RegExp(plainMarker, 'g');
        var section = 0;
        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        var references = [];
        var node;
        while ((node = walker.nextNode()) && section < sections.length) {
            while (section < sections.length && !comesBefore(node, sections[section].heading)) section++;
            if (section === sections.length) break;
            var group = sections[section];
            var parent = node.parentElement;
            if (!parent || parent.closest('a,h1,h2,h3,h4,h5,h6,pre,code,script,style,.source-credit,[data-reader-note-target],[role=doc-footnote],[role=doc-endnote]') ||
                group.before && (group.before.contains(node) || !comesBefore(group.before, node))) continue;
            var text = node.nodeValue;
            var superscript = Boolean(parent.closest('sup'));
            marker.lastIndex = 0;
            var match;
            while ((match = marker.exec(text)) && notes.length + references.length < 3000) {
                if (!superscript && /^[（(]/.test(match[0]) && !text.slice(0, match.index).trim()) continue;
                var target = group.entries[noteNumber(match[0])];
                if (target) references.push({node: node, start: match.index, label: match[0], target: target});
            }
            if (superscript && /^[0-9０-９]{1,3}$/.test(text) && notes.length + references.length < 3000) {
                var numbered = group.entries[noteNumber(text)];
                if (numbered) references.push({node: node, start: 0, label: text, target: numbered});
            }
            if (notes.length + references.length >= 3000) break;
        }
        references.reverse().forEach(function (reference) { insertReference(reference); });
    }

    function insertReference(reference, inline) {
        var chosen = reference.node.splitText(reference.start);
        chosen.splitText(reference.label.length);
        var link = document.createElement('a');
        chosen.parentNode.insertBefore(link, chosen);
        link.appendChild(chosen);
        addNote(link, reference.target, reference.label, inline);
    }

    // Some editions put a circled note directly below the paragraph and reuse its number later.
    function linkInlineNotes() {
        document.querySelectorAll('p').forEach(function (target) {
            if (notes.length >= 3000 || targets.indexOf(target) >= 0) return;
            var mark = /^([①-⑳])\s+.+(?:编者|译者|作者)注\s*[。．]?$/.exec(target.textContent.trim().replace(/\s+/g, ' '));
            var previous = target.previousElementSibling;
            if (!mark || !previous || previous.tagName !== 'P') return;
            var label = mark[1];
            var walker = document.createTreeWalker(previous, NodeFilter.SHOW_TEXT);
            var match;
            var node;
            while ((node = walker.nextNode())) {
                var start = node.nodeValue.indexOf(label);
                if (start < 0 || node.parentElement.closest('a')) continue;
                if (match || node.nodeValue.indexOf(label, start + 1) >= 0) return;
                match = {node: node, start: start, label: label, target: target};
            }
            if (match) insertReference(match, true);
        });
    }

    var plain = plainSections();
    linkInlineNotes();
    linkPlainNotes(plain);
    boundaries = targets.concat(plain.map(function (group) { return group.heading; }),
        Array.from(document.querySelectorAll('hr, h1, h2, h3, h4, h5, h6, .source-credit')));
    plain.forEach(function (group) { boundaries = boundaries.concat(group.blocks); });

    window.readerNotes = {
        preview: function (index) { return notes[index] ? excerpt(notes[index]) : null; },
        target: function (index) { return notes[index] ? notes[index].target : null; },
        returnsToText: function (index, link) { return Boolean(notes[index] && isReturnLink(link, notes[index])); }
    };
}());
