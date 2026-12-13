// Exercise the TOC navigation bridge (toCfi / displayChapterHref) without an
// Android WebView: the relevant slice of epubView.js runs in a vm sandbox
// with mocked rendition/book/bridge — same approach as epub_theme_test.js.
const fs = require('fs');
const vm = require('vm');
const assert = require('assert');

const source = fs.readFileSync(
  'third_party/flutter_epub_viewer/lib/assets/webpage/html/epubView.js',
  'utf8',
);
const start = source.indexOf('var pendingNavigation = 0;');
const end = source.indexOf('//get all chapters', start);
assert(start >= 0 && end > start, 'navigation block markers not found');

function tick() {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

function makeContext(options = {}) {
  const state = { displayed: [], errors: [], spineGets: [] };
  const rendition = {
    display(target) {
      state.displayed.push(target);
      if (options.displayResult !== undefined) return options.displayResult;
      return Promise.resolve();
    },
  };
  const book = {
    spine: {
      get(path) {
        state.spineGets.push(path);
        return options.spine ? options.spine(path) : null;
      },
    },
    load() {
      return () => Promise.resolve();
    },
  };
  const context = {
    rendition,
    book,
    xpathToCfi: options.xpathToCfi || (() => Promise.resolve(null)),
    window: {
      flutter_inappwebview: {
        callHandler(name, payload) {
          state.errors.push([name, payload]);
        },
      },
    },
    console: { error() {}, log() {} },
    Promise,
    String,
    decodeURI,
    decodeURIComponent,
  };
  vm.runInNewContext(source.slice(start, end), context);
  return { context, state };
}

function section(href, { byId = {}, load = () => Promise.resolve(), cfi } = {}) {
  return {
    href,
    document: { getElementById: (id) => byId[id] || null },
    load,
    cfiFromElement: cfi === undefined ? () => 'epubcfi(derived)' : cfi,
  };
}

async function main() {
  // 1. A plain CFI string is displayed untouched.
  {
    const { context, state } = makeContext();
    context.toCfi('epubcfi(/6/4!/4/2)');
    await tick();
    assert.deepEqual(state.displayed, ['epubcfi(/6/4!/4/2)']);
  }

  // 2. XPath targets go through xpathToCfi first.
  {
    const { context, state } = makeContext({
      xpathToCfi: () => Promise.resolve('epubcfi(/6/converted)'),
    });
    context.toCfi('/6/4');
    await tick();
    assert.deepEqual(state.displayed, ['epubcfi(/6/converted)']);
  }

  // 3. A plain chapter href resolves through the spine and opens the chapter.
  {
    const sec = section('Text/ch1.xhtml');
    const { context, state } = makeContext({ spine: () => sec });
    context.toCfi('Text/ch1.xhtml');
    await tick();
    assert.deepEqual(state.displayed, ['Text/ch1.xhtml']);
    assert.deepEqual(state.spineGets, ['Text/ch1.xhtml']);
  }

  // 4. Percent-encoded anchors are decoded and verified: the element is
  //    located, so navigation uses its CFI instead of trusting the raw href.
  {
    const sec = section('Text/ch5.xhtml', {
      byId: { 'épilogue': {} },
      cfi: () => 'epubcfi(/6/4[ch5]/10[end])',
    });
    const { context, state } = makeContext({ spine: () => sec });
    context.toCfi('Text/ch5.xhtml#%C3%A9pilogue');
    await tick();
    assert.deepEqual(state.displayed, ['epubcfi(/6/4[ch5]/10[end])']);
  }

  // 5. A missing anchor still opens the chapter start — never a silent
  //    no-op that leaves the reader on the previous page.
  {
    const sec = section('Text/ch6.xhtml');
    const { context, state } = makeContext({ spine: () => sec });
    context.toCfi('Text/ch6.xhtml#id-qui-nexiste-pas');
    await tick();
    assert.deepEqual(state.displayed, ['Text/ch6.xhtml']);
    assert.deepEqual(state.errors, []);
  }

  // 6. An unknown href reports a readable failure to Flutter.
  {
    const { context, state } = makeContext({ spine: () => null });
    context.toCfi('Text/ghost.xhtml');
    await tick();
    assert.deepEqual(state.displayed, []);
    assert.equal(state.errors.length, 1);
    const [name, payload] = state.errors[0];
    assert.equal(name, 'displayError');
    assert.match(payload.message, /introuvable/);
    assert.equal(payload.target, 'Text/ghost.xhtml');
  }

  // 7. A rejected rendition.display() surfaces as displayError instead of
  //    disappearing (the old behaviour: silent failure).
  {
    const { context, state } = makeContext({
      displayResult: Promise.reject(new Error('No Section Found')),
    });
    context.toCfi('epubcfi(/6/missing)');
    await tick();
    await tick();
    assert.equal(state.errors.length, 1);
    assert.match(state.errors[0][1].message, /introuvable/);
  }

  // 8. Race: a slower, older tap must never land after a newer one.
  {
    let releaseSlow;
    const slow = new Promise((resolve) => {
      releaseSlow = resolve;
    });
    const sections = {
      'Text/slow.xhtml': section('Text/slow.xhtml', { load: () => slow }),
      'Text/fast.xhtml': section('Text/fast.xhtml'),
    };
    const { context, state } = makeContext({ spine: (p) => sections[p] || null });
    context.toCfi('Text/slow.xhtml#anchor');
    context.toCfi('Text/fast.xhtml');
    await tick();
    releaseSlow();
    await tick();
    await tick();
    assert.deepEqual(state.displayed, ['Text/fast.xhtml']);
  }

  // 9. A section preload failure falls back to the chapter start.
  {
    const sec = section('Text/broken.xhtml', {
      load: () => Promise.reject(new Error('boom')),
    });
    const { context, state } = makeContext({ spine: () => sec });
    context.toCfi('Text/broken.xhtml#anchor');
    await tick();
    await tick();
    assert.deepEqual(state.displayed, ['Text/broken.xhtml']);
  }

  console.log('TOC navigation (hrefs, anchors, races, failures): OK');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
