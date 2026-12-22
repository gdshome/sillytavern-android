const { test }=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('app/src/main/assets/bridge.js','utf8');
function make({cards=[],fetcher,generating=false,select,extra={},document}={}) {
    const calls=[];
    let current={characters:cards,characterId:undefined,groupId:null,
        isGenerating:()=>generating,getRequestHeaders:()=>({'Content-Type':'application/json','X-CSRF-Token':'mock-session-token'}),
        selectCharacterById:async(id,options)=>{calls.push({id,options});current.characterId=id;current.groupId=null;},
        ...extra
    };
    if(select)current.selectCharacterById=select;
    const window={SillyTavern:{getContext:()=>current}};
    const sandbox={window,document,fetch:async(...args)=>{calls.push(args);return fetcher(...args);},btoa,Uint8Array};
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

test('readiness waits for a usable CSRF token and initial loading overlay',async()=>{
    let token;
    let visible=true;
    const {api,calls}=make({extra:{getRequestHeaders:()=>({'X-CSRF-Token':token})},
        document:{querySelector:()=>({getClientRects:()=>visible?[{}]:[]})},
        fetcher:async()=>new Response('[]')});
    assert.equal(api.ready(),false);
    await assert.rejects(api.list(),/still initializing/);
    assert.equal(calls.length,0);
    token='undefined';assert.equal(api.ready(),false);
    token='valid-session-token';assert.equal(api.ready(),false);
    visible=false;assert.equal(api.ready(),true);
    assert.deepEqual(data(await api.list()),[]);
});
test('stale session token requests a safe WebUI reload without returning private token',async()=>{
    const {api,calls}=make({fetcher:async(url)=>{
        if(url==='/csrf-token')return new Response(JSON.stringify({token:'never-expose-this-token'}));
        return new Response('{}',{status:403});
    }});
    await assert.rejects(api.list(),err=>err.message==='SESSION_RELOAD_REQUIRED'&&!err.message.includes('never-expose'));
    assert.deepEqual(calls.map(c=>c[0]),['/api/characters/all','/csrf-token']);
    assert.equal(calls[1][1].credentials,'same-origin');
    assert.equal(calls[1][1].redirect,'error');
    assert.equal(calls[1][1].cache,'no-store');
});
test('transient 403 with a synchronized token is retried exactly once',async()=>{
    let requests=0;
    const {api,calls}=make({fetcher:async(url)=>{
        if(url==='/csrf-token')return new Response(JSON.stringify({token:'mock-session-token'}));
        return ++requests===1?new Response('{}',{status:403}):new Response(JSON.stringify([{avatar:'name.png',name:'Name'}]));
    }});
    assert.equal(data(await api.list())[0].name,'Name');
    assert.equal(requests,2);
    assert.deepEqual(calls.map(c=>c[0]),['/api/characters/all','/csrf-token','/api/characters/all']);
});
test('persistent access denial is surfaced; never bypasses authentication or security',async()=>{
    const {api,calls}=make({fetcher:async(url)=>{
        if(url==='/csrf-token')return new Response(JSON.stringify({token:'mock-session-token'}));
        return new Response('{}',{status:403});
    }});
    await assert.rejects(api.list(),/API forbidden \(HTTP 403\)/);
    assert.equal(calls.length,3);
    const probeForbidden=make({fetcher:async()=>new Response('{}',{status:403})});
    await assert.rejects(probeForbidden.api.list(),/Access refused.*403/);
    assert.equal(probeForbidden.calls.length,2);
});
test('no reload requested while a roleplay response is still generating',async()=>{
    const {api}=make({generating:true,fetcher:async(url)=>url==='/csrf-token'
        ? new Response(JSON.stringify({token:'different-token'})):new Response('{}',{status:403})});
    await assert.rejects(api.list(),/Wait for the current reply/);
});

test('reuses already-loaded SillyTavern cards without duplicate authenticated POST',async()=>{
    const {api,calls}=make({cards:[{avatar:'Aiko.png',name:'Aiko',description:'never export',chat:'Chat 1'}],
        fetcher:async()=>{throw new Error('redundant network call')}});
    assert.deepEqual(data(await api.list()),[{avatar:'Aiko.png',name:'Aiko',favourite:false,hasChat:true}]);
    assert.equal(calls.length,0);
    assert.equal(await api.open('Aiko.png'),true);
    assert.equal(calls[0].id,0);
});
test('an empty loaded library does not conceal a server rejection',async()=>{
    const {api,calls}=make({cards:[],fetcher:async()=>new Response('{}',{status:401})});
    await assert.rejects(api.list(),/401/);
    assert.equal(calls.length,1);
});
test('the native list reflects updates to the WebUI character state',async()=>{
    const rows=[{avatar:'old.png',name:'Old'}];
    const {api,calls}=make({cards:rows});
    assert.equal(data(await api.list())[0].name,'Old');
    rows.splice(0,1,{avatar:'new.png',name:'New'});
    assert.equal(data(await api.list())[0].name,'New');
    assert.equal(calls.length,0);
});
