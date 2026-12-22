const { test }=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('app/src/main/assets/bridge.js','utf8');
function make({cards=[],fetcher,generating=false,select,extra={}}={}) {
    const calls=[];
    let current={characters:cards,characterId:undefined,groupId:null,
        isGenerating:()=>generating,getRequestHeaders:()=>({'Content-Type':'application/json','X-CSRF-Token':'mock-session-token'}),
        selectCharacterById:async(id,options)=>{calls.push({id,options});current.characterId=id;current.groupId=null;},
        ...extra
    };
    if(select)current.selectCharacterById=select;
    const window={SillyTavern:{getContext:()=>current}};
    const sandbox={window,fetch:async(...args)=>{calls.push(args);return fetcher(...args);},btoa,Uint8Array};
    vm.runInNewContext(source,sandbox);
    return {api:window.TavernMobileBridge,calls,current};
}
const data=val=>JSON.parse(JSON.stringify(val));
test('list uses same-origin POST and existing CSRF headers; strips character secrets',async()=>{
    const rows=[{avatar:'Aiko.png',name:'Aiko',fav:'true',chat:'story',description:'secret',data:{system_prompt:'secret'}},
        {avatar:'Reina.png',name:'Reina',data:{extensions:{fav:true}}},
        {avatar:'Aiko.png',name:'Duplicate'},{avatar:'../escape.png',name:'bad'}, {avatar:'none',name:'bad'}];
    const {api,calls}=make({fetcher:async()=>new Response(JSON.stringify(rows))});
    const cards=data(await api.list());
    assert.deepEqual(cards,[{avatar:'Aiko.png',name:'Aiko',favourite:true,hasChat:true},{avatar:'Reina.png',name:'Reina',favourite:true,hasChat:false}]);
    const [url,opts]=calls[0];
    assert.equal(url,'/api/characters/all');assert.equal(opts.method,'POST');
    assert.equal(opts.credentials,'same-origin');assert.equal(opts.redirect,'error');
    assert.equal(opts.headers['X-CSRF-Token'],'mock-session-token');
});
test('session expired is not presented as empty library',async()=>{
    const {api}=make({fetcher:async()=>new Response('{}',{status:401})});
    await assert.rejects(api.list(),/HTTP 401/);
});
test('selects current character by stable avatar rather than position or name',async()=>{
    const {api,calls}=make({cards:[{avatar:'b.png',name:'Same name'},{avatar:'a.png',name:'Same name'}]});
    assert.equal(await api.open('a.png'),true);
    assert.equal(calls[0].id,1);assert.equal(calls[0].options.switchMenu,false);
});
test('busy generation never switches characters',async()=>{
    const {api,calls}=make({cards:[{avatar:'a.png'}],generating:true});
    await assert.rejects(api.open('a.png'),/finish/);assert.equal(calls.length,0);
});
test('deleted character and unconfirmed switch fail explicitly',async()=>{
    let {api}=make({cards:[{avatar:'a.png'}]});
    await assert.rejects(api.open('deleted.png'),/no longer available/);
    ({api}=make({cards:[{avatar:'a.png'}],select:async()=>{}}));
    await assert.rejects(api.open('a.png'),/could not switch/);
});
test('newly imported character can be refreshed and opened',async()=>{
    const cards=[];
    const {api,calls}=make({cards,extra:{getCharacters:async()=>cards.push({avatar:'new.png'})}});
    assert.equal(await api.open('new.png'),true);assert.equal(calls[0].id,0);
});
test('thumbnail uses encoded name and does not permit redirects',async()=>{
    const buffer=Uint8Array.from([0xFF,0xD8,0xFF,0xD9]);
    const {api,calls}=make({fetcher:async()=>new Response(buffer,{headers:{'content-type':'image/jpeg'}})});
    assert.equal(await api.thumbnail('Aiko #1.png'),Buffer.from(buffer).toString('base64'));
    assert.equal(calls[0][0],'/thumbnail?type=avatar&file=Aiko%20%231.png');
    assert.equal(calls[0][1].redirect,'error');
    assert.equal(await api.thumbnail('../a.png'),null);
});
test('thumbnail rejects HTML, SVG, and oversized payloads',async()=>{
    for(const [mime,bytes] of [['text/html',5],['image/svg+xml',5],['image/png',256*1024+1]]){
        const {api}=make({fetcher:async()=>new Response(new Uint8Array(bytes),{headers:{'content-type':mime}})});
        assert.equal(await api.thumbnail('Aiko.png'),null);
    }
});
test('missing context produces a login/readiness error',async()=>{
    const window={};vm.runInNewContext(source,{window});
    await assert.rejects(window.TavernMobileBridge.list(),/Sign in/);
});
