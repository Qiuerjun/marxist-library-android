/* Reader controls for sanitized local documents. */
(function () {
    'use strict';
    var blocks = Array.from(document.querySelectorAll('[data-reading-anchor]'));
    var notes = window.readerNotes;
    var noteReturn = null;
    var illustrationsReady = false;
    var sections = [];
    var chapterStarts = [];
    var sectionJump = null;
    var readingEdge = 24;
    var paged = false;
    var motionEnabled = true;
    function animateTurns() {
        return motionEnabled && !matchMedia('(prefers-reduced-motion: reduce)').matches;
    }
    var lastPageAnchor = null;
    var pendingFont = null;

    // Android WebView may report innerWidth as several columns while it computes the minimum zoom.
    // The CSS column stride is exactly 100vw, independent of that zoom estimate.
    function viewportWidth() {
        return Math.max(1, document.documentElement.clientWidth);
    }

    function pageX() {
        return Math.round(window.scrollX / viewportWidth());
    }

    function showPage(number, animate) {
        var last = Math.max(0, Math.round(document.documentElement.scrollWidth / viewportWidth()) - 1);
        var page = Math.min(last, Math.max(0, number));
        var smooth = animate && animateTurns();
        window.scrollTo({left: page * viewportWidth(), top: 0, behavior: smooth ? 'smooth' : 'auto'});
    }

    function showRect(rect) {
        showPage(Math.floor((window.scrollX + rect.left + 1) / viewportWidth()), false);
    }

    function reveal(node) {
        var panel = node.closest('details');
        if (panel) panel.open = true;
        if (paged) showRect(node.getClientRects()[0] || node.getBoundingClientRect());
        else node.scrollIntoView({block: 'start', inline: 'nearest', behavior: 'auto'});
    }

    // Reflow of columns changes page numbers, but the first visible text stays the same.
    var resizing = 0;
    window.addEventListener('resize', function () {
        if (!paged) return;
        clearTimeout(resizing);
        resizing = setTimeout(function () {
            resizing = 0;
            if (!paged) return;
            if (noteReturn) jumpToFootnote(noteReturn.index);
            else if (lastPageAnchor) scrollToAnchor(lastPageAnchor);
            else showPage(pageX(), false);
        }, 90);
    });

    function normalized(text) {
        return text.replace(/\s+/g, ' ').trim();
    }

    function compact(text) {
        return text.replace(/\s+/g, '');
    }

    function currentBlock() {
        var edge = Math.min(readingEdge, document.documentElement.clientHeight / 5);
        var hit = document.elementFromPoint(viewportWidth() / 2, edge);
        var block = hit && hit.closest('[data-reading-anchor]');
        if (block) return block;
        return blocks.find(function (item) {
            if (!item.getClientRects().length) return false;
            if (!paged) return item.getBoundingClientRect().bottom > edge;
            return Array.prototype.some.call(item.getClientRects(), function (rect) {
                return rect.right > 0 && rect.left < viewportWidth() && rect.bottom > 0;
            });
        }) || blocks[blocks.length - 1];
    }

    // Backups count Unicode code points. DOM ranges count UTF-16 units. Only surrogate
    // pairs change the offset, so avoid allocating an array per character on every scroll.
    function pointCount(text, end) {
        var pairs = /[\uD800-\uDBFF][\uDC00-\uDFFF]/g;
        var count = end;
        while (pairs.test(text) && pairs.lastIndex <= end) count--;
        return count;
    }

    function unitOffset(text, points) {
        var pairs = /[\uD800-\uDBFF][\uDC00-\uDFFF]/g;
        var end = points;
        while (pairs.test(text) && pairs.lastIndex - 2 < end) end++;
        return Math.min(text.length, end);
    }

    function quoteStart(block) {
        var text = block.textContent;
        var size = 192;
        var quote = normalized(text.slice(0, size));
        while (quote.length < 90 && size < text.length) {
            size *= 2;
            quote = normalized(text.slice(0, size));
        }
        return quote.slice(0, 90).replace(/[\uD800-\uDBFF]$/, '');
    }

    function offsetInside(block, node, offset) {
        if (!node || !block.contains(node)) return 0;
        if (node === block.firstChild && node.nodeType === Node.TEXT_NODE) return pointCount(node.data, offset);
        var prefix = document.createRange();
        prefix.selectNodeContents(block);
        prefix.setEnd(node, offset);
        var text = prefix.toString();
        return pointCount(text, text.length);
    }

    function locate() {
        var block = currentBlock();
        if (!block) return {anchor: '', quote: '', offset: 0};
        var bounds = block.getBoundingClientRect();
        if (paged) {
            var fragmentRect = Array.prototype.find.call(block.getClientRects(), function (rect) {
                return rect.left >= 0 && rect.left < viewportWidth();
            });
            if (fragmentRect) bounds = fragmentRect;
        }
        var y = Math.max(1, Math.min(readingEdge, document.documentElement.clientHeight - 1, bounds.bottom - 1));
        var probe = (bounds.top < 0 || paged && block.getBoundingClientRect().left < 0) && document.caretRangeFromPoint
            ? document.caretRangeFromPoint(bounds.left + 2, y) : null;
        var offset = probe ? offsetInside(block, probe.startContainer, probe.startOffset) : 0;
        return {anchor: block.id, quote: quoteStart(block), offset: offset};
    }

    function fragment(value) {
        try { return decodeURIComponent(value); } catch (_) { return value; }
    }

    function anchorNode(id) {
        return document.getElementById(id) || document.getElementById(fragment(id)) ||
            Array.from(document.getElementsByName(fragment(id))).find(function (node) { return node.tagName === 'A'; });
    }

    function target(location) {
        var identified = location.anchor ? anchorNode(location.anchor) : null;
        // Jsoup's indexed quotes include spaces at line breaks, where textContent may have none.
        var quote = compact(location.quote || '');
        if (identified && (!quote || compact(identified.textContent).indexOf(quote) !== -1)) return identified;
        if (!quote) return null;
        var matches = blocks.filter(function (node) { return compact(node.textContent).indexOf(quote) !== -1; });
        return matches.length === 1 ? matches[0] : null;
    }

    function landing(node) {
        // Named anchors often sit on a blank line separated from their heading by a horizontal rule.
        if (!node.matches('a, span') || node.childElementCount || normalized(node.textContent)) return node;
        var parent = node.parentElement;
        var marker = parent && parent.matches('p, div') && !normalized(parent.textContent) ? parent : node;
        for (var next = marker.nextSibling; next; next = next.nextSibling) {
            if (next.nodeType === Node.TEXT_NODE && normalized(next.nodeValue)) break;
            if (next.nodeType !== Node.ELEMENT_NODE || next.matches('br, hr') ||
                (!normalized(next.textContent) && !next.matches('img, table'))) continue;
            return next;
        }
        return node;
    }

    function orderedMarkers(ids) {
        return ids.map(function (id) {
            var node = anchorNode(id);
            return node && {id: id, node: landing(node)};
        }).filter(Boolean).sort(function (left, right) {
            if (left.node === right.node) return 0;
            return left.node.compareDocumentPosition(right.node) & Node.DOCUMENT_POSITION_PRECEDING ? 1 : -1;
        });
    }

    // Several table-of-contents entries may share a file. Use document order
    // instead of measuring every section on each scroll, even in paged mode.
    function chapterAt(id) {
        if (!chapterStarts.length) return null;
        var current = anchorNode(id);
        if (!current) return null;
        for (var i = chapterStarts.length - 1; i >= 0; i--) {
            var start = chapterStarts[i];
            if (start.node === current || start.node.compareDocumentPosition(current) & Node.DOCUMENT_POSITION_FOLLOWING)
                return start.id;
        }
        return '';
    }

    function scrollToAnchor(location) {
        sectionJump = null;
        if (!location.anchor && !location.quote) {
            lastPageAnchor = null;
            window.scrollTo(0, 0);
            return true;
        }
        var block = target(location);
        if (!block) return false;
        var destination = landing(block);
        if (paged) lastPageAnchor = location;
        var left = location.offset || 0;
        if (!left) {
            reveal(destination);
            var section = sections.find(function (item) { return item.id === location.anchor || item.node === destination; });
            if (section && !location.quote) sectionJump = {section: section, y: paged ? window.scrollX : window.scrollY};
            return true;
        }
        // Jump directly to the saved character, without first painting the paragraph's first page.
        var panel = destination.closest('details');
        if (panel) panel.open = true;
        var walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
        var node;
        while ((node = walker.nextNode())) {
            var text = node.data;
            var start = unitOffset(text, left);
            if (start < text.length) {
                var end = start + (text.codePointAt(start) > 0xffff ? 2 : 1);
                var range = document.createRange();
                range.setStart(node, start);
                range.setEnd(node, end);
                var character = range.getBoundingClientRect();
                if (!character.height) break;
                if (paged) showRect(character);
                else window.scrollBy(0, character.top - 5);
                return true;
            }
            left -= pointCount(text, text.length);
        }
        reveal(destination);
        return true;
    }

    function snapshot() {
        var y = paged ? window.scrollX : window.scrollY;
        if (sectionJump && Math.abs(y - sectionJump.y) > 1) sectionJump = null;
        var section = sectionJump && sectionJump.section;
        var anchor = section ? {anchor: section.id, quote: '', offset: 0} : locate();
        if (!section) {
            for (var index = sections.length - 1; index >= 0; index--) {
                var rect = sections[index].node.getBoundingClientRect();
                if (paged ? rect.left >= viewportWidth() : rect.top > readingEdge) continue;
                section = sections[index];
                break;
            }
        }
        return {anchor: anchor, section: section ? section.id : '', y: y, width: viewportWidth(),
            height: paged ? document.documentElement.scrollWidth : document.documentElement.scrollHeight,
            viewport: paged ? viewportWidth() : document.documentElement.clientHeight, paged: paged};
    }

    function readPosition() {
        var place = noteReturn || (plainTouch && plainTouch.origin) || snapshot();
        // A fallback font can fit the requested line on the preceding page.
        // Keep the requested offset until the real font has laid out the columns.
        if (paged && !noteReturn && !resizing && !pendingFont) lastPageAnchor = place.anchor;
        var max = Math.max(0, place.height - place.viewport);
        var progress = max === 0 || place.y >= max - 1 ? 100 : Math.floor(100 * place.y / max);
        return Object.assign({}, place.anchor, {section: place.section, chapter: chapterAt(place.anchor.anchor),
            progress: progress, atFootnote: noteReturn !== null});
    }

    function jumpToFootnote(index) {
        var target = notes && notes.target(index);
        if (!target) return false;
        if (!noteReturn) noteReturn = snapshot();
        noteReturn.index = index;
        reveal(target);
        return true;
    }

    function returnFromFootnote() {
        if (!noteReturn) return false;
        var place = noteReturn;
        noteReturn = null;
        if (!paged && !place.paged && place.width === viewportWidth() && place.height === document.documentElement.scrollHeight) {
            window.scrollTo(0, place.y);
            return true;
        }
        return scrollToAnchor(place.anchor);
    }

    function selection(withCursor) {
        var picked = window.getSelection();
        if (!picked || picked.rangeCount === 0 || picked.isCollapsed) return null;
        var range = picked.getRangeAt(0);
        var start = range.startContainer;
        var element = start.nodeType === Node.ELEMENT_NODE ? start : start.parentElement;
        var block = element && element.closest('[data-reading-anchor]');
        var location = block ? {
            anchor: block.id,
            quote: quoteStart(block),
            offset: offsetInside(block, start, range.startOffset)
        } : locate();
        var words = picked.toString().trim();
        if (words.length > 30000) return {tooLong: true};
        location.selection = words;
        if (withCursor) {
            var parts = speechIndex();
            for (var i = 0; i < parts.length; i++) {
                var part = parts[i];
                if (part.nodes ? part.nodes.indexOf(start) < 0 : !part.owner.contains(start)) continue;
                var spans = [];
                speechText(part, spans);
                for (var j = 0; j < spans.length; j++) {
                    var run = spans[j];
                    if (run.node === start && range.startOffset <= run.offset + run.end - run.start) {
                        location.cursor = {block: i, offset: run.start + Math.max(0, range.startOffset - run.offset)};
                        break;
                    }
                }
                break;
            }
        }
        return location;
    }

    function expandSelection(unit) {
        var picked = window.getSelection();
        if (!picked || !picked.rangeCount || picked.isCollapsed) return false;
        var range = picked.getRangeAt(0).cloneRange();
        if (unit === 'all') range.selectNodeContents(document.body);
        else {
            function extend(node, offset, before) {
                var element = node.nodeType === 1 ? node : node.parentElement;
                var block = element.closest('p,li,blockquote,pre,[data-reading-anchor]');
                if (!block) return;
                var walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
                var prefix = document.createRange();
                prefix.selectNodeContents(block);
                prefix.setEnd(node, offset);
                var point = prefix.toString().length;
                var text = block.textContent;
                if (unit === 'paragraph') point = before ? 0 : text.length;
                else if (before) {
                    while (point && !/[。！？!?；\n]/.test(text[point - 1])) point--;
                } else {
                    while (point < text.length && !/[。！？!?；\n]/.test(text[point - 1])) point++;
                    while (point < text.length && /[”’」』]/.test(text[point])) point++;
                }
                var current;
                while ((current = walker.nextNode())) {
                    if (point <= current.length) {
                        if (before) range.setStart(current, point);
                        else range.setEnd(current, point);
                        return;
                    }
                    point -= current.length;
                }
            }
            extend(range.startContainer, range.startOffset, true);
            extend(range.endContainer, range.endOffset, false);
        }
        picked.setBaseAndExtent(range.startContainer, range.startOffset, range.endContainer, range.endOffset);
        return !picked.isCollapsed;
    }

    function excerptParagraphs(start) {
        var parts = speechIndex(), rows = [], length = 0, i = start;
        for (; i < parts.length && i < start + 80 && length < 32000; i++) {
            var part = parts[i];
            if (part.owner.closest('details:not([open])')) continue;
            var text = speechText(part);
            if (!text) continue;
            rows.push({index: i, text: text.length > 30000 ? '' : text});
            length += text.length;
        }
        return {rows: rows, next: i < parts.length ? i : -1};
    }

    // A stored selection starts in one anchored block and can extend into later blocks.
    // Compare rendered characters across nodes before making any changes to the page.
    function matchingSpans(block, start, text) {
        var wanted = compact(text);
        if (!wanted) return [];
        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        walker.currentNode = block;
        var position = 0;
        var spans = [];
        var node;
        while ((node = walker.nextNode())) {
            var value = node.nodeValue;
            if (start >= value.length) {
                start -= value.length;
                continue;
            }
            var from = -1;
            var to = 0;
            for (var index = start; index < value.length; index++) {
                var character = value.charAt(index);
                if (/\s/.test(character)) continue;
                if (character !== wanted.charAt(position)) return [];
                if (from < 0) from = index;
                to = index + 1;
                position++;
                if (position === wanted.length) {
                    spans.push([node, from, to]);
                    return spans;
                }
            }
            if (from >= 0) spans.push([node, from, to]);
            start = 0;
        }
        return [];
    }

    function restoreMarks(marks) {
        Array.from(document.querySelectorAll('mark[data-library-mark]')).forEach(function (mark) {
            var parent = mark.parentNode;
            while (mark.firstChild) parent.insertBefore(mark.firstChild, mark);
            parent.removeChild(mark);
            parent.normalize();
        });
        marks.forEach(function (item, index) {
            var block = target(item);
            if (!block || !item.selection) return;
            var text = block.textContent;
            var stored = unitOffset(text, item.offset || 0);
            var spans = matchingSpans(block, stored, item.selection);
            var exact = text.indexOf(item.selection);
            if (!spans.length && exact >= 0) spans = matchingSpans(block, exact, item.selection);
            spans.forEach(function (span) {
                var chosen = span[0].splitText(span[1]);
                chosen.splitText(span[2] - span[1]);
                var mark = document.createElement('mark');
                mark.setAttribute('data-library-mark', String(index));
                chosen.parentNode.insertBefore(mark, chosen);
                mark.appendChild(chosen);
            });
        });
    }

    // Some archive pages (liushaoqi/1967/001.htm) put an entire book page in one
    // anchored cell. Only the title and signature have child anchors. Keep intervening
    // text and inline emphasis in source order without adding IDs or changing bookmarks.
    var speechParts = null;
    function speechIndex() {
        if (speechParts) return speechParts;
        var parts = [], run = [];
        function flush() {
            if (!run.length) return;
            var owner = run[0].parentElement;
            parts.push({owner: owner, nodes: run, anchor: owner.closest('[data-reading-anchor]')});
            run = [];
        }
        function visit(node) {
            if (node.nodeType === Node.TEXT_NODE) {
                if (run.length || /\S/.test(node.data)) run.push(node);
                return;
            }
            if (node.nodeType !== Node.ELEMENT_NODE ||
                node.matches('script, style, [hidden], .reader-source-indent, .reader-trail, .reader-edition-tools, .source-credit')) return;
            var anchored = node.hasAttribute('data-reading-anchor');
            var boundary = anchored || node.matches('p, div, br, hr, table, td, th, li, pre, blockquote, h1,h2,h3,h4,h5,h6, details, summary, section');
            if (boundary) flush();
            if (anchored && !node.querySelector('[data-reading-anchor]')) {
                parts.push({owner: node, anchor: node});
                return;
            }
            node.childNodes.forEach(visit);
            if (boundary) flush();
        }
        visit(document.body);
        speechParts = parts;
        return parts;
    }

    function speechStart(parts) {
        var edge = Math.min(readingEdge, document.documentElement.clientHeight / 5);
        var hit = document.elementFromPoint(viewportWidth() / 2, edge);
        var anchor = hit && hit.closest('[data-reading-anchor]');
        var direct = anchor && parts.findIndex(function (part) { return part.owner === anchor && !part.nodes; });
        if (anchor && direct >= 0) return direct;
        var range = document.createRange();
        var first = parts.findIndex(function (part) {
            var box = part.owner;
            if (part.nodes) {
                range.setStartBefore(part.nodes[0]);
                range.setEndAfter(part.nodes[part.nodes.length - 1]);
                box = range;
            }
            if (!paged) return box.getBoundingClientRect().bottom > edge;
            return Array.prototype.some.call(box.getClientRects(), function (rect) {
                return rect.right > 0 && rect.left < viewportWidth() && rect.bottom > 0;
            });
        });
        return first < 0 ? Math.max(0, parts.length - 1) : first;
    }

    // TTS uses UTF-16 units in normalized text, not the code-point offsets in saved bookmarks.
    // Build the node map only for the paragraph being spoken.
    function speechText(block, spans) {
        var walker = !block.nodes && document.createTreeWalker(block.owner, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
        var text = '', space = false, node, i = 0;
        while ((node = walker ? walker.nextNode() : block.nodes[i++])) {
            if (node.nodeType === Node.ELEMENT_NODE) {
                if (node.tagName === 'BR') space = true;
                continue;
            }
            if (node.parentElement.closest('.reader-source-indent, script, style, [hidden]')) continue;
            var words = /\S+/g, word, previous = 0;
            while ((word = words.exec(node.data))) {
                if (text && (space || word.index > previous)) text += ' ';
                if (spans) spans.push({node: node, offset: word.index, start: text.length, end: text.length + word[0].length});
                text += word[0];
                previous = words.lastIndex;
                space = false;
            }
            if (previous < node.length) space = true;
        }
        return text;
    }

    var speechBlock = null, speechSpans = [], speechCue = null, speechOverlay = null;
    var nativeHighlight = window.CSS && CSS.highlights && window.Highlight;

    function paintSpeech(follow) {
        if (nativeHighlight) CSS.highlights.delete('reader-voice');
        if (speechOverlay) speechOverlay.remove();
        speechOverlay = null;
        if (!speechCue) return;
        var block = speechIndex()[speechCue.block];
        if (!block) return;
        if (block !== speechBlock) {
            speechBlock = block;
            speechSpans = [];
            speechText(block, speechSpans);
        }
        var start = speechCue.start, end = speechCue.end;
        var first = speechSpans.findIndex(function (part) { return part.end > start; });
        if (first < 0 || speechSpans[first].start >= end) return;
        var left = speechSpans[first], right = left;
        for (var i = first + 1; i < speechSpans.length && speechSpans[i].start < end; i++) right = speechSpans[i];
        var range = document.createRange();
        range.setStart(left.node, left.offset + Math.max(0, start - left.start));
        range.setEnd(right.node, right.offset + Math.min(end, right.end) - right.start);
        var rects = range.getClientRects();
        if (!rects.length) return;
        if (nativeHighlight) {
            CSS.highlights.set('reader-voice', new Highlight(range));
        } else {
            // Older WebViews: draw above the page without splitting text, bookmarks or links.
            speechOverlay = document.createElement('div');
            speechOverlay.setAttribute('aria-hidden', 'true');
            speechOverlay.className = 'reader-voice-overlay';
            Array.prototype.forEach.call(rects, function (rect) {
                if (!rect.width || !rect.height) return;
                var line = document.createElement('span');
                line.style.cssText = 'left:' + (scrollX + rect.left) + 'px;top:' + (scrollY + rect.top) +
                    'px;width:' + rect.width + 'px;height:' + rect.height + 'px';
                speechOverlay.appendChild(line);
            });
            document.documentElement.appendChild(speechOverlay);
        }
        if (!follow || noteReturn || plainTouch || !window.getSelection().isCollapsed) return;
        var head = rects[0], tail = rects[rects.length - 1];
        if (paged) {
            if (head.left < 0 || head.left >= viewportWidth()) showRect(head);
        } else {
            var height = document.documentElement.clientHeight;
            var bottom = tail.bottom - head.top < height * .7 ? tail.bottom : head.bottom;
            if (head.top < 0 || bottom > height - 6) {
                window.scrollBy({top: head.top - height * .22, behavior: animateTurns() ? 'smooth' : 'auto'});
            }
        }
    }

    function speaking(block, start, end) {
        speechCue = block === null ? null : {block: block, start: start, end: end};
        if (!speechCue) {
            speechBlock = null;
            speechSpans = [];
        }
        paintSpeech(true);
    }

    window.addEventListener('resize', function () {
        if (speechOverlay) paintSpeech(false);
    });

    function spokenParagraphs(cursor) {
        var chunks = [];
        var parts = speechIndex();
        var start = cursor ? cursor.block : speechStart(parts);
        var end = Math.min(start + 300, parts.length);
        for (var index = start; index < end; index++) {
            var block = parts[index];
            if (block.owner.closest('details:not([open])') && !block.owner.closest('summary')) continue;
            var text = speechText(block);
            if (!text) continue;
            if (/^(中文)?马克思主义文库\s*(?:-+>|→|»|›|>)/.test(text) ||
                /^(?:(?:目录|目次|[上下]一?[页篇章])[\s|｜<>←→]*)+$/.test(text) &&
                (block.owner.closest('a[href]') || block.owner.querySelector('a[href]'))) continue;
            var offset = cursor && index === start ? cursor.offset : 0;
            while (offset < text.length) {
                if (chunks.length >= 60) return {chunks: chunks, next: {block: index, offset: offset}};
                var cut = Math.min(offset + 1400, text.length);
                if (cut < text.length) {
                    var punctuation = Math.max(text.lastIndexOf('。', cut - 1), text.lastIndexOf('；', cut - 1), text.lastIndexOf('，', cut - 1));
                    if (punctuation >= offset + 499) cut = punctuation + 1;
                    else if (/[\uD800-\uDBFF]/.test(text.charAt(cut - 1))) cut--;
                }
                chunks.push({text: text.slice(offset, cut), anchor: block.anchor ? block.anchor.id : '', block: index, offset: offset});
                offset = cut;
            }
        }
        return {chunks: chunks, next: end < parts.length ? {block: end, offset: 0} : null};
    }

    function retryImage(image) {
        if (image.hasAttribute('data-image-retried')) return;
        image.setAttribute('data-image-retried', '');
        var source = image.getAttribute('src').split('?')[0];
        image.src = source + '?retry=' + Date.now();
    }

    document.querySelectorAll('img[src]').forEach(function (image) {
        image.addEventListener('error', function () {
            if (illustrationsReady) retryImage(image);
        });
        image.addEventListener('load', function () {
            if (paged && lastPageAnchor && !noteReturn) { scrollToAnchor(lastPageAnchor); return; }
            if (!sectionJump || noteReturn || Math.abs(window.scrollY - sectionJump.y) > 1) return;
            sectionJump.section.node.scrollIntoView({block: 'start', inline: 'nearest'});
            sectionJump.y = window.scrollY;
        });
    });
    // A tap that ends an existing selection must not also dismiss the reader tools.
    var interactive = 'a[href], button, input, select, textarea, summary, details, img, mark, [role=button]';
    var tapEdges = false;
    var autoHide = false;
    var plainTouch = null;
    function cancelDrag() {
        var touch = plainTouch;
        plainTouch = null;
        if (touch && touch.origin && paged) showPage(touch.page, false);
    }
    document.addEventListener('touchstart', function (event) {
        cancelDrag();
        pendingFont = null;
        var point = event.touches[0];
        plainTouch = event.touches.length === 1 && window.getSelection().isCollapsed &&
            !event.target.closest(interactive)
            ? {x: point.clientX, y: point.clientY, top: window.scrollY, page: paged ? pageX() : 0, time: Date.now()} : null;
    }, {passive: true});
    document.addEventListener('touchcancel', cancelDrag);
    document.addEventListener('contextmenu', cancelDrag);
    document.addEventListener('touchmove', function (event) {
        if (!paged || !plainTouch || !animateTurns() || event.touches.length !== 1 ||
            !window.getSelection().isCollapsed || event.target.closest('table:not([data-reader-layout-table]), pre')) return;
        var point = event.touches[0];
        var dx = plainTouch.x - point.clientX;
        if (!plainTouch.origin) {
            if (Math.abs(dx) < 10 || Math.abs(dx) < Math.abs(point.clientY - plainTouch.y) * 1.45) return;
            // Keep the committed anchor stable until the finger releases the page.
            plainTouch.origin = snapshot();
        }
        var width = viewportWidth();
        window.scrollTo(plainTouch.page * width + Math.max(-width, Math.min(width, dx)), 0);
    }, {passive: true});
    document.addEventListener('touchend', function (event) {
        if (!plainTouch || !event.isTrusted) return;
        var point = event.changedTouches[0];
        var distance = plainTouch.y - point.clientY;
        var horizontal = point.clientX - plainTouch.x;
        if (paged && (plainTouch.origin || Math.abs(horizontal) > 10)) {
            var speed = Math.abs(horizontal) / Math.max(1, Date.now() - plainTouch.time);
            var commit = (Math.abs(horizontal) >= Math.min(84, viewportWidth() * .22) ||
                (speed >= .52 && Math.abs(horizontal) > 24)) && Math.abs(horizontal) > Math.abs(distance) * 1.45 &&
                !event.target.closest('table:not([data-reader-layout-table]), pre') && window.getSelection().isCollapsed;
            var start = plainTouch.page;
            var dragged = !!plainTouch.origin;
            plainTouch = null;
            if (commit || dragged) showPage(start + (commit ? (horizontal < 0 ? 1 : -1) : 0), true);
            return;
        }
        if (!paged && autoHide && distance > 64 && distance > Math.abs(point.clientX - plainTouch.x) &&
            window.scrollY > plainTouch.top + 20 && window.getSelection().isCollapsed) {
            window.location.href = '/reader/tools?hide';
        }
        if (Math.abs(distance) > 10 || Math.abs(point.clientX - plainTouch.x) > 10) plainTouch = null;
    }, {passive: true});
    document.addEventListener('click', function (event) {
        var marked = event.target.closest('mark[data-library-mark]');
        if (marked && !marked.closest('a[href]') && event.isTrusted && window.getSelection().isCollapsed) {
            window.location.href = '/reader/mark/' + marked.getAttribute('data-library-mark');
            return;
        }
        var tap = plainTouch;
        plainTouch = null;
        if (tap && Date.now() - tap.time < 500 && event.isTrusted && !event.defaultPrevented && event.detail === 1 &&
            window.getSelection().isCollapsed &&
            !event.target.closest(interactive)) {
            if (event.clientX > viewportWidth() * .25 && event.clientX < viewportWidth() * .75) {
                window.location.href = '/reader/tools';
            } else if (tapEdges) {
                if (paged) {
                    showPage(pageX() + (event.clientX < viewportWidth() / 2 ? -1 : 1), true);
                    return;
                }
                var line = parseFloat(getComputedStyle(document.body).lineHeight) || 32;
                var step = Math.max(line, document.documentElement.clientHeight - line);
                window.scrollBy({top: event.clientX < viewportWidth() / 2 ? -step : step,
                    behavior: animateTurns() ? 'smooth' : 'auto'});
            }
            return;
        }
        var link = event.target.closest('a[href^="#"]');
        if (!link || event.defaultPrevented || event.ctrlKey || event.metaKey) return;
        if (noteReturn) {
            if (notes.returnsToText(noteReturn.index, link)) {
                event.preventDefault();
                returnFromFootnote();
                return;
            }
            noteReturn = null;
        }
        var id = fragment(link.getAttribute('href').slice(1));
        if (id && scrollToAnchor({anchor: id})) event.preventDefault();
    });

    window.archiveReader = {
        position: readPosition,
        gestures: function (edges, hide, motion) {
            motionEnabled = motion !== false;
            document.documentElement.style.setProperty('--duration', motionEnabled ? '.25s' : '0s');
            tapEdges = edges;
            autoHide = hide;
        },
        seekPercent: function (percent) {
            if (noteReturn || !Number.isFinite(percent)) return;
            cancelDrag();
            pendingFont = null;
            sectionJump = null;
            var root = document.documentElement;
            var fraction = Math.min(100, Math.max(0, percent)) / 100;
            if (paged) showPage(Math.round(fraction * (root.scrollWidth / viewportWidth() - 1)), false);
            else window.scrollTo(0, Math.round(fraction * (root.scrollHeight - root.clientHeight)));
        },
        contents: function (ids) { sections = orderedMarkers(ids); },
        chapters: function (ids) { chapterStarts = orderedMarkers(ids); },
        go: function (location) {
            noteReturn = null;
            return scrollToAnchor(location);
        },
        selection: selection,
        expandSelection: expandSelection,
        expanded: function (unit) {
            if (!expandSelection(unit)) return null;
            var result = selection(true);
            window.getSelection().removeAllRanges();
            return result;
        },
        excerptParagraphs: excerptParagraphs,
        marks: function (marks) {
            restoreMarks(marks);
            speechParts = null;
            if (speechCue) {
                speechBlock = null;
                paintSpeech(false);
            }
        },
        speaking: speaking,
        speech: spokenParagraphs,
        reloadImages: function () {
            // The first WebView request can finish before the script observes its failure.
            illustrationsReady = true;
            document.querySelectorAll('img[src]').forEach(function (image) {
                if (image.complete && !image.naturalWidth) retryImage(image);
            });
        },
        typography: function (values, keepPosition) {
            var root = document.documentElement.style;
            var changes = Object.keys(values).filter(function (name) {
                return root.getPropertyValue('--' + name) !== String(values[name]);
            });
            var reflow = changes.some(function (name) {
                return ['size', 'spacing', 'margin', 'face', 'paragraph-gap', 'first-indent', 'measure', 'paged'].indexOf(name) !== -1;
            });
            var place = keepPosition && reflow && !noteReturn ? snapshot().anchor : null;
            changes.forEach(function (name) { root.setProperty('--' + name, values[name]); });
            document.documentElement.setAttribute('data-ready', '');
            paged = root.getPropertyValue('--paged') === 'yes';
            if (paged) document.documentElement.setAttribute('data-paged', '');
            else document.documentElement.removeAttribute('data-paged');
            if (reflow) pendingFont = null;
            if (document.fonts && values.face === 'WenKai,serif' && reflow) {
                var loading = pendingFont = document.fonts.load('18px WenKai');
                loading.then(function () {
                    if (pendingFont !== loading) return;
                    pendingFont = null;
                    if (noteReturn) jumpToFootnote(noteReturn.index);
                    else if (paged && lastPageAnchor) scrollToAnchor(lastPageAnchor);
                    else if (place) scrollToAnchor(place);
                }, function () { if (pendingFont === loading) pendingFont = null; });
            }
            if (noteReturn && reflow) {
                noteReturn.width = 0;
                jumpToFootnote(noteReturn.index);
            } else if (place) scrollToAnchor(place);
            if (reflow && speechOverlay) paintSpeech(false);
        },
        previewFootnote: function (index) { return notes && notes.preview(index); },
        jumpToFootnote: jumpToFootnote,
        returnFromFootnote: returnFromFootnote
    };
}());
