'use strict';
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const script = fs.readFileSync('app/src/main/assets/cfi-reader/reader.js', 'utf8');
const messages = [], instances = [];
function fakeBook() {
  let resolveDisplay, rejectDisplay;
  const handlers = {}, highlights = [], calls = [];
  const book = {
    open(url) { calls.push(['open',url]); return Promise.resolve(); },
    renderTo(id,settings) {
      calls.push(['settings',settings]);
      const r = { on(name,callback){ handlers[name]=callback; },
        display(value) { calls.push(['display',value]); return new Promise((resolve,reject)=>{resolveDisplay=resolve;rejectDisplay=reject;}); },
        currentLocation(){return {start:{cfi:'epubcfi(/6/2!/4/2:4)'}};},
        themes:{fontSize(v){calls.push(['fontSize',v]);},override(k,v){calls.push(['style',k,v]);},removeOverride(k){calls.push(['removeStyle',k]);}},
        annotations:{highlight(value){highlights.push(value);}, remove(value,type){calls.push(["remove",value,type]);}}, destroy(){}, direction(v){calls.push(['direction',v]);}, next(){calls.push(['next']);}, prev(){calls.push(['prev']);} };
      book.rendition=r; return r;
    }, destroy(){}, loaded:{navigation:Promise.resolve({toc:[]})},
    load(){return Promise.resolve();},spine:{spineItems:[{document:{documentElement:{textContent:'chapitre et texte'}},load(){return Promise.resolve();},find(){return [{cfi:'epubcfi(/6/2!/4/2:4)',excerpt:'chapitre et texte'}];},unload(){}}]},
    locations:{generate(){return Promise.resolve();},percentageFromCfi(){return 0.5;}},
    getRange(target){return target.includes("/6/100") ? Promise.reject(new Error("not found")) : Promise.resolve({});},
    get resolve(){return resolveDisplay;}, get reject(){return rejectDisplay;}, handlers, highlights, calls
  };
  instances.push(book); return book;
}
const context={document:{documentElement:{style:{}},body:{style:{}},getElementById(){return {style:{}};}},window:{EpinalBridge:{post(raw){messages.push(JSON.parse(raw));}}},ePub:fakeBook,Promise,JSON,String,Array};
vm.createContext(context); vm.runInContext(script,context);
(async()=>{
  assert.equal(messages[0].event,'hostReady');
  const api=context.window.epinal, pos='epubcfi(/6/2!/4/2:12)', note='epubcfi(/6/2!/4/2,/1:0,/1:3)';
  api.open(pos,[note]);
  const first=instances[0];
  assert.equal(first.calls.find(x=>x[0]==='settings')[1].flow,'scrolled');
  assert.equal(first.calls.find(x=>x[0]==='settings')[1].allowScriptedContent,false);
  api.configure(24,2); assert.ok(first.calls.some(x=>x[0]==='fontSize' && x[1]==='24px'));
  assert.ok(first.calls.some(x=>x[0]==='style' && x[1]==='background-color' && x[2]==='#171717'));
  const old=first.calls.length;api.configure(100,99);assert.equal(first.calls.length,old);
  assert.equal(first.calls.find(x=>x[0]==='display')[1],pos);
  first.handlers.relocated({start:{cfi:pos}});
  assert.equal(messages.filter(m=>m.event==='position').length,0);
  first.resolve(); await Promise.resolve(); await Promise.resolve();
  assert.deepEqual(first.highlights,[note]);
  api.unhighlight(note);assert.deepEqual(first.calls.find(x=>x[0]==='remove'),['remove',note,'highlight']);
  assert.ok(messages.some(m=>m.event==='ready'));
  assert.ok(messages.some(m=>m.event==='position'));
  const before=first.calls.length; api.display('https://evil.invalid/a'); assert.equal(first.calls.length,before);
  api.search('texte','search-1'); await new Promise(resolve=>setImmediate(resolve));
  assert.ok(messages.some(m=>m.event==='searchResults' && m.data.items.length===1 && m.data.token==='search-1'));
  api.transferExport(pos,'export-1'); await Promise.resolve(); await Promise.resolve();
  assert.ok(messages.some(m=>m.event==='transferExport' && m.data.cfi===pos && m.data.progress===0.5));
  api.transferImport(pos,'import-1'); await new Promise(resolve=>setImmediate(resolve));
  const blockedCount=messages.filter(m=>m.event==='position').length;
  first.handlers.relocated({start:{cfi:pos}});
  assert.equal(messages.filter(m=>m.event==='position').length,blockedCount);
  first.resolve();await new Promise(resolve=>setImmediate(resolve));
  assert.ok(messages.some(m=>m.event==='transferImport' && m.data.token==='import-1'));
  api.transferFinish('import-1',true);first.handlers.relocated({start:{cfi:pos}});
  assert.equal(messages.filter(m=>m.event==='position').length,blockedCount+1);
  api.transferImport('epubcfi(/6/100!/4/2)','bad-import');
  await new Promise(resolve=>setImmediate(resolve));
  const beforeRestore=messages.filter(m=>m.event==='position').length;
  first.handlers.relocated({start:{cfi:pos}});
  assert.equal(messages.filter(m=>m.event==='position').length,beforeRestore);
  first.resolve();await new Promise(resolve=>setImmediate(resolve));
  assert.ok(messages.some(m=>m.event==='transferError' && m.data.token==='bad-import'));
  api.open('epubcfi(/6/4!/4/2)',[]); const second=instances[1];
  second.reject(new Error('invalid cfi')); await Promise.resolve();await Promise.resolve();
  assert.ok(messages.some(m=>m.event==='error'));
  const count=messages.filter(m=>m.event==='position').length;
  second.handlers.relocated({start:{cfi:pos}}); assert.equal(messages.filter(m=>m.event==='position').length,count);
  async function modeTest(mode,expectedFlow,direction,swipes) {
    api.configureMode(mode);api.open(pos,[]);
    const instance=instances[instances.length-1];
    const settings=instance.calls.find(x=>x[0]==='settings')[1];
    assert.equal(settings.flow,expectedFlow);assert.equal(settings.defaultDirection,direction);
    instance.handlers.started();
    if(mode!=='longStrip') assert.ok(instance.calls.some(x=>x[0]==='direction' && x[1]===direction));
    instance.resolve();await Promise.resolve();await Promise.resolve();
    const contents={window:{innerWidth:1000,innerHeight:1000,getSelection(){return {isCollapsed:true,toString(){return '';}};}}};
    for(const [dx,dy,expected] of swipes) {
      const before=instance.calls.length, messageCount=messages.length;
      instance.handlers.touchstart({touches:[{clientX:500,clientY:500}]},contents);
      instance.handlers.touchend({changedTouches:[{clientX:500+dx,clientY:500+dy}]},contents);
      if(mode==='flipBook' && expected) {
        assert.deepEqual(instance.calls.slice(before),[]);
        assert.ok(messages.slice(messageCount).some(m=>m.event==='pageTurn' && m.data.forward===(expected==='next')));
      } else assert.deepEqual(instance.calls.slice(before).map(x=>x[0]),expected ? [expected] : []);
    }
    contents.window.getSelection=()=>({isCollapsed:false,toString(){return 'passage';}});
    const before=instance.calls.length;
    instance.handlers.touchstart({touches:[{clientX:500,clientY:500}]},contents);
    instance.handlers.touchend({changedTouches:[{clientX:100,clientY:500}]},contents);
    assert.equal(instance.calls.length,before);
  }
  await modeTest('leftToRight','paginated','ltr',[[-500,0,'next'],[500,0,'prev'],[-10,0,null],[300,300,null]]);
  await modeTest('rightToLeft','paginated','rtl',[[500,0,'next'],[-500,0,'prev']]);
  await modeTest('vertical','paginated','ltr',[[0,-500,'next'],[0,500,'prev'],[300,300,null]]);
  await modeTest('longStrip','scrolled','ltr',[[0,-500,null]]);
  await modeTest('flipBook','paginated','ltr',[[-500,0,'next']]);
  console.log('CFI reader bridge tests passed');
})().catch(e=>{console.error(e);process.exitCode=1;});
