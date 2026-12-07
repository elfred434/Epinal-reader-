/* Experimental EPUB.js bridge. EPUB content runs in script-disabled sandboxed iframes. */
(function () {
  'use strict';
  let book, rendition, ready = false, generation = 0;
  function send(event, data) {
    try { window.EpinalBridge.post(JSON.stringify({ event: event, data: data || {} })); } catch (_) {}
  }
  function cfi(value) { return typeof value === 'string' && value.length < 8192 && /^epubcfi\([\s\S]+\)$/.test(value); }
  window.epinal = {
    open: function (initial, highlights) {
      const token = ++generation;
      ready = false;
      try {
        if (rendition) { try { rendition.destroy(); } catch (_) {} }
        if (book) { try { book.destroy(); } catch (_) {} }
        book = ePub();
        const opening = book.open('https://reader.epinal.invalid/book/');
        opening.catch(function (error) { if (token === generation) send('error', { message: String(error).slice(0, 500) }); });
        rendition = book.renderTo('viewer', {
          width: '100%', height: '100%', manager: 'continuous', flow: 'paginated',
          spread: 'none', allowScriptedContent: false, allowPopups: false
        });
        rendition.on('relocated', function (loc) {
          if (token === generation && ready && loc && loc.start && cfi(loc.start.cfi)) send('position', { cfi: loc.start.cfi });
        });
        rendition.on('selected', function (range, contents) {
          try {
            const selected = contents.window.getSelection().toString().slice(0, 5000);
            if (token === generation && ready && cfi(range) && selected.trim()) send('selection', { cfi: range, text: selected });
          } catch (_) {}
        });
        const target = cfi(initial) ? initial : undefined;
        if (initial && !target) { send('error', { message: 'Position CFI invalide : position originale conservée.' }); return; }
        Promise.resolve(rendition.display(target)).then(function () {
          if (token !== generation) return;
          (Array.isArray(highlights) ? highlights : []).slice(0, 2000).forEach(function (item) {
            try { if (cfi(item)) rendition.annotations.highlight(item, {}, null, 'hl', { fill: '#ffd84d', 'fill-opacity': '0.35' }); } catch (_) {}
          });
          ready = true;
          send('ready', {});
          const loc = rendition.currentLocation();
          if (loc && loc.start && cfi(loc.start.cfi)) send('position', { cfi: loc.start.cfi });
        }).catch(function (error) { if (token === generation) send('error', { message: 'Position ou livre non lisible : ' + String(error).slice(0, 400) }); });
      } catch (error) { send('error', { message: String(error).slice(0, 500) }); }
    },
    next: function () { if (ready) rendition.next(); },
    previous: function () { if (ready) rendition.prev(); },
    display: function (target) { if (ready && typeof target === 'string' && target.length < 8192 && (cfi(target) || (!/^[a-z][a-z0-9+.-]*:/i.test(target) && !target.startsWith('//') && !target.includes('\\')))) rendition.display(target).catch(function (e) { send('error', {message:String(e).slice(0,500)}); }); },
    highlight: function (target) { if (ready && cfi(target)) { try { rendition.annotations.highlight(target, {}, null, 'hl', {fill:'#ffd84d','fill-opacity':'0.35'}); } catch (_) {} } },
    toc: function () {
      if (!ready) return;
      book.loaded.navigation.then(function (nav) {
        const rows=[];
        function visit(items, depth) {
          if (!Array.isArray(items) || depth > 6) return;
          items.forEach(function (entry) {
            if (rows.length < 300 && typeof entry.href === 'string') rows.push({ label: String(entry.label || 'Section').slice(0,200), href: entry.href.slice(0,2000), depth: depth });
            visit(entry.subitems, depth+1);
          });
        }
        visit(nav.toc, 0); send('toc', {items:rows});
      }).catch(function (e) { send('error', {message:String(e).slice(0,500)}); });
    }
  };
  send('hostReady', {});
})();
