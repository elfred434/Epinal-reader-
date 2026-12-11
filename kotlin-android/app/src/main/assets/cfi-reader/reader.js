/* Experimental EPUB.js bridge. EPUB content runs in script-disabled sandboxed iframes. */
(function () {
  'use strict';
  let book, rendition, ready = false, generation = 0, transfer = null, readerFont=18, readerTheme=0, searchSerial=0, readingMode='longStrip';
  function send(event, data) {
    try { window.EpinalBridge.post(JSON.stringify({ event: event, data: data || {} })); } catch (_) {}
  }
  function cfi(value) { return typeof value === 'string' && value.length < 8192 && /^epubcfi\([\s\S]+\)$/.test(value); }
  let locationsRequested = false;
  function sendPosition(loc) {
    if (!loc || !loc.start || !cfi(loc.start.cfi)) return;
    const payload = { cfi: loc.start.cfi };
    let p = null;
    try {
      if (book && book.locations && typeof book.locations.percentageFromCfi === 'function') {
        const v = book.locations.percentageFromCfi(loc.start.cfi);
        if (typeof v === 'number' && isFinite(v) && v >= 0 && v <= 1) p = v;
      }
    } catch (_) {}
    if (p === null && typeof loc.start.percentage === 'number' && isFinite(loc.start.percentage) && loc.start.percentage >= 0 && loc.start.percentage <= 1) p = loc.start.percentage;
    if (p !== null) payload.progress = p;
    send('position', payload);
    if (!locationsRequested && book && book.locations && typeof book.locations.generate === 'function') {
      locationsRequested = true;
      Promise.resolve(book.locations.generate(1600)).then(function () {
        const current = rendition && rendition.currentLocation ? rendition.currentLocation() : null;
        if (current && current.start && cfi(current.start.cfi)) sendPosition(current);
      }).catch(function () {});
    }
  }
  function applyAppearance() {
    if (!rendition) return;
    const colors=[['#ffffff','#1d1d1d'],['#f4ecd9','#43372a'],['#171717','#e8e8e8'],['#e9e4ce','#343a2e']][readerTheme];
    document.documentElement.style.backgroundColor=colors[0];
    document.body.style.backgroundColor=colors[0];
    const viewer=document.getElementById('viewer');if(viewer) viewer.style.backgroundColor=colors[0];
    rendition.themes.fontSize(readerFont+'px');
    rendition.themes.override('background-color',colors[0],true);
    rendition.themes.override('color',colors[1],true);
    if (readerTheme===3) rendition.themes.override('line-height','1.7',true);
    else rendition.themes.removeOverride('line-height');
  }
  window.epinal = {
    configure: function (font, theme) {
      if (!Number.isInteger(font) || font<12 || font>36 || !Number.isInteger(theme) || theme<0 || theme>3) return;
      readerFont=font;readerTheme=theme;
      applyAppearance();
    },
    configureMode: function (mode) {
      if (!['leftToRight','rightToLeft','vertical','longStrip','flipBook'].includes(mode)) return;
      readingMode=mode;
    },
    open: function (initial, highlights) {
      const token = ++generation;
      ready = false; transfer = null; searchSerial++;
      try {
        if (rendition) { try { rendition.destroy(); } catch (_) {} }
        if (book) { try { book.destroy(); } catch (_) {} }
        book = ePub();
        const opening = book.open('https://reader.epinal.invalid/book/');
        opening.catch(function (error) { if (token === generation) send('error', { message: String(error).slice(0, 500) }); });
        rendition = book.renderTo('viewer', {
          width: '100%', height: '100%', manager: 'continuous',
          flow: readingMode==='longStrip' ? 'scrolled' : 'paginated',
          defaultDirection: readingMode==='rightToLeft' ? 'rtl' : 'ltr',
          spread: 'none', allowScriptedContent: false, allowPopups: false
        });
        const mode=readingMode;
        rendition.on('started', function () {
          if (token===generation && mode!=='longStrip') rendition.direction(mode==='rightToLeft' ? 'rtl' : 'ltr');
        });
        let touchStart=null;
        rendition.on('touchstart', function (event, contents) {
          touchStart=null;
          if (!ready || transfer || mode==='longStrip' || !event.touches || event.touches.length!==1) return;
          const w=contents && contents.window;
          if (!w || !w.innerWidth || !w.innerHeight) return;
          touchStart={x:event.touches[0].clientX/w.innerWidth,y:event.touches[0].clientY/w.innerHeight,contents:contents};
        });
        rendition.on('touchend', function (event, contents) {
          const start=touchStart;touchStart=null;
          if (!start || !ready || transfer || start.contents!==contents || !event.changedTouches || event.changedTouches.length!==1) return;
          const w=contents.window, sel=w.getSelection();
          if (!w.innerWidth || !w.innerHeight || (sel && !sel.isCollapsed && String(sel).trim())) return;
          const dx=event.changedTouches[0].clientX/w.innerWidth-start.x,dy=event.changedTouches[0].clientY/w.innerHeight-start.y;
          let turn=0;
          if (mode==='vertical') {
            if (Math.abs(dy)>=0.12 && Math.abs(dy)>=Math.abs(dx)*1.3) turn=dy<0 ? 1 : -1;
          } else if (Math.abs(dx)>=0.12 && Math.abs(dx)>=Math.abs(dy)*1.3) turn=(mode==='rightToLeft' ? dx>0 : dx<0) ? 1 : -1;
          if (turn && mode==='flipBook') send('pageTurn',{forward:turn>0,fromTop:start.y<0.5});
          else if (turn>0) rendition.next();else if (turn<0) rendition.prev();
        });
        applyAppearance();
        rendition.on('relocated', function (loc) {
          if (token === generation && ready && !transfer && loc && loc.start && cfi(loc.start.cfi)) sendPosition(loc);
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
          if (loc && loc.start && cfi(loc.start.cfi)) sendPosition(loc);
        }).catch(function (error) { if (token === generation) send('error', { message: 'Position ou livre non lisible : ' + String(error).slice(0, 400) }); });
      } catch (error) { send('error', { message: String(error).slice(0, 500) }); }
    },
    search: function (query, token) {
      if (!ready || typeof query !== 'string' || query.trim().length<2 || query.length>200 || typeof token !== 'string') return;
      const currentBook=book, currentGeneration=generation, serial=++searchSerial;
      const items=currentBook.spine.spineItems.slice(), hits=[];
      let index=0, skipped=0, limited=false;
      function next() {
        if (currentGeneration!==generation || serial!==searchSerial) return Promise.resolve();
        if (index>=items.length || hits.length>=1000) {limited=limited || index<items.length;return Promise.resolve();}
        const item=items[index++], alreadyLoaded=!!item.document;
        return Promise.resolve().then(function () {return item.load(currentBook.load.bind(currentBook));}).then(function () {
          const text=item.document && item.document.documentElement ? item.document.documentElement.textContent : null;
          if (typeof text !== 'string' || text.length>2000000) {skipped++;return;}
          const found=item.find(query.trim());
          for (const hit of found) {
            if (hits.length>=1000) {limited=true;break;}
            if (hit && cfi(hit.cfi)) hits.push({cfi:hit.cfi,excerpt:String(hit.excerpt || '').slice(0,200)});
          }
        }).catch(function () {skipped++;}).then(function () {
          if (!alreadyLoaded) {try {item.unload();} catch (_) {}}
          return next();
        });
      }
      next().then(function () {if(currentGeneration===generation && serial===searchSerial) send('searchResults',{token:token,items:hits,skipped:skipped,limited:limited});});
    },
    transferExport: function (target, token) {
      if (!ready || transfer || !cfi(target) || typeof token !== 'string') return;
      const currentGeneration = generation, currentBook = book;
      Promise.resolve(currentBook.locations.generate(1600)).then(function () {
        if (generation !== currentGeneration) return;
        const progress = currentBook.locations.percentageFromCfi(target);
        if (typeof progress !== 'number' || !Number.isFinite(progress) || progress < 0 || progress > 1) throw new Error('Progression indisponible');
        send('transferExport', {token:token, cfi:target, progress:progress});
      }).catch(function (e) {if (generation === currentGeneration) send('transferError',{token:token,message:String(e).slice(0,300)});});
    },
    transferImport: function (target, token) {
      if (!ready || transfer || !cfi(target) || typeof token !== 'string') return;
      const currentGeneration=generation, loc=rendition.currentLocation();
      transfer={token:token, previous:loc && loc.start && cfi(loc.start.cfi) ? loc.start.cfi : ''};
      Promise.resolve().then(function () { return book.getRange(target); }).then(function (range) {
        if (!range) throw new Error('Position introuvable dans le livre');
        return rendition.display(target);
      }).then(function () {
        if (currentGeneration === generation && transfer && transfer.token === token) send('transferImport',{token:token});
      }).catch(function (e) {
        if (currentGeneration === generation && transfer && transfer.token === token) {
          const previous=transfer.previous;
          if (!previous) { ready=false; transfer=null; send('transferFatal',{token:token,message:String(e).slice(0,300)}); return; }
          Promise.resolve(rendition.display(previous)).then(function () {
            if (currentGeneration === generation && transfer && transfer.token === token) {transfer=null;send('transferError',{token:token,message:String(e).slice(0,300)});}
          }).catch(function () {
            if (currentGeneration === generation && transfer && transfer.token === token) {ready=false;transfer=null;send('transferFatal',{token:token,message:'Impossible de restaurer la position précédente.'});}
          });
        }
      });
    },
    transferFinish: function (token, accepted) {
      if (!transfer || transfer.token !== token) return;
      const previous=transfer.previous, currentGeneration=generation;
      if (accepted || !previous) {transfer=null;return;}
      Promise.resolve(rendition.display(previous)).then(function () {
        if(currentGeneration === generation && transfer && transfer.token === token) transfer=null;
      }).catch(function () {
        if(currentGeneration === generation && transfer && transfer.token === token) {ready=false;transfer=null;send('transferFatal',{token:token,message:'Impossible de restaurer la position précédente.'});}
      });
    },
    next: function () { if (ready && !transfer) rendition.next(); },
    previous: function () { if (ready && !transfer) rendition.prev(); },
    display: function (target) { if (ready && !transfer && typeof target === 'string' && target.length < 8192 && (cfi(target) || (!/^[a-z][a-z0-9+.-]*:/i.test(target) && !target.startsWith('//') && !target.includes('\\')))) rendition.display(target).catch(function (e) { send('error', {message:String(e).slice(0,500)}); }); },
    highlight: function (target) { if (ready && cfi(target)) { try { rendition.annotations.highlight(target, {}, null, 'hl', {fill:'#ffd84d','fill-opacity':'0.35'}); } catch (_) {} } },
    unhighlight: function (target) { if (ready && cfi(target)) { try { rendition.annotations.remove(target, 'highlight'); } catch (_) {} } },
    toc: function () {
      if (!ready) return;
      book.loaded.navigation.then(function (nav) {
        const rows=[];
        function visit(items, depth) {
          if (!Array.isArray(items) || depth > 6) return;
          items.forEach(function (entry) {
            if (rows.length < 2000 && typeof entry.href === 'string') rows.push({ label: String(entry.label || 'Sans titre').slice(0,200), href: entry.href.slice(0,2000), depth: depth });
            visit(entry.subitems, depth+1);
          });
        }
        visit(nav.toc, 0); send('toc', {items:rows});
      }).catch(function (e) { send('error', {message:String(e).slice(0,500)}); });
    }
  };
  send('hostReady', {});
})();
