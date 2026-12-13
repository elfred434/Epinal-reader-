/* Glue de lecture Épinal Kotlin autour d'epub.js (mêmes moteur et utilitaires
   CFI que le lecteur Flutter). Toutes les actions passent par Reader.* ;
   les événements remontent via window.AndroidBridge. */
(function () {
  'use strict';
  var Bridge = window.AndroidBridge || {
    onPosition: function () {}, onSelection: function () {}, onSearchResults: function () {},
    onToc: function () {}, onReady: function () {}, onVisibleText: function () {},
    onError: function (m) { console.error(m); }
  };
  var State = { book: null, ren: null, mode: 'ltr', theme: 'light', fontSize: 18,
                locationsReady: false, currentContents: null, currentCfi: null, ready: false };

  var THEMES = {
    light:   { body: '#ffffff', text: '#1a1a1a', margin: '0.6em' },
    sepia:   { body: '#f4ecd8', text: '#5b4636', margin: '0.7em' },
    dark:    { body: '#121212', text: '#dcdcdc', margin: '0.6em' },
    comfort: { body: '#f7efe2', text: '#43382e', margin: '0.9em', leading: '1.7' }
  };

  function flowFor(mode) { return mode === 'longstrip' ? 'scrolled-doc' : 'paginated'; }

  function renditionOptions(mode) {
    var opts = { width: '100%', height: '100%', flow: flowFor(mode), spread: 'none',
                 allowScriptedContent: false };
    if (mode === 'rtl') opts.direction = 'rtl';
    return opts;
  }

  function registerThemes() {
    var t = THEMES[State.theme] || THEMES.light;
    State.ren.themes.register('epinal', {
      body: { background: t.body, color: t.text, 'line-height': t.leading || '1.5' },
      'a': { color: 'inherit' },
      'h1,h2,h3,h4': { color: t.text, 'text-align': 'left' }
    });
    // Taille de texte via un style global injecté dans chaque conteneur.
    State.ren.themes.register('epinal-font', { html: { 'font-size': State.fontSize + 'px' } });
    State.ren.themes.select('epinal');
    State.ren.themes.select('epinal-font');
    // Fond de page + marge intérieure (indépendant des styles du livre).
    try {
      var style = document.createElement('style');
      style.id = 'epinal-frame';
      style.textContent = 'html{background:' + t.body + ' !important;} ' +
        'body{background:' + t.body + ' !important;color:' + t.text + ';} ' +
        '.epinal-margin{margin:0 ' + t.margin + ' !important;}';
      if (!document.getElementById('epinal-frame')) document.head.appendChild(style);
      else document.getElementById('epinal-frame').textContent = style.textContent;
    } catch (e) {}
  }

  function progressFromCfi(cfi) {
    try {
      if (State.locationsReady && State.book.locations) {
        var p = State.book.locations.percentageFromCfi(cfi);
        if (typeof p === 'number' && !isNaN(p)) return Math.max(0, Math.min(1, p));
      }
      var spine = State.book.spine.spineItems;
      for (var i = 0; i < spine.length; i++) {
        if (spine[i].cfiBase && cfi.indexOf(spine[i].cfiBase) === 0) return spine.length > 1 ? i / (spine.length - 1) : 0;
      }
    } catch (e) {}
    return 0;
  }

  function onRelocated(ev) {
    try {
      var start = ev && ev.start;
      if (!start) return;
      State.currentCfi = start.cfi;
      var progress = progressFromCfi(start.cfi);
      Bridge.onPosition(start.cfi, progress);
    } catch (e) { Bridge.onError('relocated:' + e); }
  }

  function recreate(opts, initialCfi) {
    var viewer = document.getElementById('viewer');
    if (State.ren) { try { State.ren.destroy(); } catch (e) {} }
    viewer.innerHTML = '';
    State.ren = State.book.renderTo('viewer', opts);
    registerThemes();
    State.ren.on('relocated', onRelocated);
    State.ren.on('rendered', function (section, contents) {
      State.currentContents = contents;
      try {
        contents.document.addEventListener('click', function (ev) {
          var a = ev.target.closest ? ev.target.closest('a[href]') : null;
          if (a) ev.preventDefault(); // navigation interne gérée par epub.js
        });
      } catch (e) {}
    });
    State.ren.on('selected', function (cfi, contents) {
      try {
        var text = contents.range(cfi).toString();
        Bridge.onSelection(text, cfi);
      } catch (e) {}
    });
    return initialCfi ? State.ren.display(initialCfi) : State.ren.display();
  }

  var Reader = {
    init: function (cfg) {
      cfg = cfg || {};
      State.mode = cfg.mode || 'ltr';
      State.theme = cfg.theme || 'light';
      State.fontSize = cfg.fontSize || 18;
      try {
        State.book = ePub('/book.epub');
        State.book.ready.then(function () {
          return recreate(renditionOptions(State.mode), cfg.initialCfi || null);
        }).then(function () {
          (cfg.highlights || []).forEach(function (cfi) {
            try { State.ren.annotations.highlight(cfi, { type: 'highlight' }, null, 'epinal-hl'); } catch (e) {}
          });
          return State.book.locations.generate(1024);
        }).then(function () {
          State.locationsReady = true;
          State.ready = true;
          Bridge.onReady();
        }).catch(function (e) { Bridge.onError('init:' + e); });
      } catch (e) { Bridge.onError('init:' + e); }
    },

    setMode: function (mode) {
      if (!State.ren || mode === State.mode) return;
      var cfi = State.currentCfi;
      State.mode = mode;
      recreate(renditionOptions(mode), cfi).catch(function (e) { Bridge.onError('mode:' + e); });
    },

    setTheme: function (theme) {
      State.theme = theme;
      if (State.ren) registerThemes();
    },

    setFontSize: function (px) {
      State.fontSize = px;
      if (State.ren) registerThemes();
    },

    next: function () {
      if (!State.ren) return;
      if (State.mode === 'animated') flip();
      State.ren.next().catch(function () {});
    },

    prev: function () {
      if (!State.ren) return;
      if (State.mode === 'animated') flip();
      State.ren.prev().catch(function () {});
    },

    display: function (cfi) {
      if (!State.ren || !cfi) return;
      State.ren.display(cfi).catch(function (e) { Bridge.onError('display:' + e); });
    },

    seek: function (progress) {
      if (!State.ren || !State.book) return;
      try {
        if (State.locationsReady) {
          var cfi = State.book.locations.cfiFromPercentage(Math.max(0, Math.min(1, progress)));
          if (cfi) { State.ren.display(cfi).catch(function () {}); return; }
        }
        var spine = State.book.spine.spineItems;
        var idx = Math.min(spine.length - 1, Math.max(0, Math.floor(progress * spine.length)));
        if (spine[idx]) State.ren.display(spine[idx].href).catch(function () {});
      } catch (e) {}
    },

    toc: function () {
      if (!State.book) return;
      State.book.loaded.navigation.then(function (nav) {
        var items = (nav && nav.toc ? nav.toc : []).map(function (c) {
          return { href: c.href, label: c.label || '', level: c.level || 0 };
        });
        Bridge.onToc(JSON.stringify(items));
      }).catch(function (e) { Bridge.onError('toc:' + e); });
    },

    search: function (query) {
      if (!State.book || !query) { Bridge.onSearchResults('[]'); return; }
      var results = [];
      var spine = State.book.spine.spineItems;
      var pending = spine.length;
      if (!pending) { Bridge.onSearchResults('[]'); return; }
      spine.forEach(function (section) {
        section.load(State.book.load.bind(State.book)).then(function () {
          try {
            var found = section.find(query) || [];
            found.forEach(function (f) {
              if (results.length < 200) results.push({ cfi: f.cfi, excerpt: f.excerpt || '' });
            });
          } catch (e) {}
          return section.unload();
        }).catch(function () {}).then(function () {
          pending--;
          if (pending === 0) Bridge.onSearchResults(JSON.stringify(results));
        });
      });
    },

    addHighlight: function (cfi) {
      try { State.ren.annotations.highlight(cfi, { type: 'highlight' }, null, 'epinal-hl'); } catch (e) {}
    },

    removeHighlight: function (cfi) {
      try { State.ren.annotations.remove(cfi, 'highlight'); } catch (e) {}
    },

    getVisibleText: function () {
      try {
        if (State.currentContents && State.currentContents.document) {
          var text = State.currentContents.document.body.innerText || '';
          Bridge.onVisibleText(text);
          return;
        }
      } catch (e) {}
      Bridge.onVisibleText('');
    },

    snapshotForFlip: function () { /* réservé : captures temporaires en mémoire */ }
  };

  function flip() {
    try {
      var viewer = document.getElementById('viewer');
      viewer.classList.remove('epinal-flip');
      void viewer.offsetWidth;
      viewer.classList.add('epinal-flip');
      setTimeout(function () { viewer.classList.remove('epinal-flip'); }, 460);
    } catch (e) {}
  }

  window.Reader = Reader;
})();
