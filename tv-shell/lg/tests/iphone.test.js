// Execute the actual iPhone script in a fake Scriptable runtime. No network.
const test = require('node:test')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const fs = require('node:fs')
const path = require('node:path')
const source = fs.readFileSync(path.join(__dirname,'../iphone/IndiTV-Renew.js'),'utf8')
const prefix = 'https://developer.lge.com/secure/'
const reset = prefix+'ResetDevModeSession.dev?sessionToken='
const check = prefix+'CheckDevModeSession.dev?sessionToken='
const token = 'SyntheticOnly123'
const url = reset + token
const accepted = {result:'success'}

async function run(options = {}) {
  let stored = options.saved
  let completed = false
  let secure = false
  const messages = [], calls = [], outputs = [], notices = []
  const choices = [...(options.choices || [])]
  const env = {
    config:{runsInApp:!options.auto, runsWithSiri:false},
    args:{shortcutParameter:options.parameter},
    Keychain:{
      contains(){return stored !== undefined},
      get(){if(options.locked)throw Error(url); return stored},
      set(k,v){stored=v},remove(){stored=undefined}
    },
    Alert:class {
      addSecureTextField(){secure=true}
      textFieldValue(){return options.url || url}
      addAction(){} addCancelAction(){} addDestructiveAction(){}
      async presentAlert(){messages.push(this.message || this.title);return choices.shift() ?? 0}
    },
    Request:class {
      constructor(address){this.address=address;calls.push(this)}
      async loadString(){
        const res = calls.length === 1 ? options.reset : options.check
        this.response = {statusCode:200,url:this.address,...options.response}
        if (options.redirect) this.redirectResult=this.onRedirect({url:'https://elsewhere.invalid/'})
        if (options.offline) throw Error(this.address)
        if (res !== undefined) return typeof res === 'string' ? res : JSON.stringify(res)
        return JSON.stringify(calls.length === 1 ? accepted : {...accepted,errorMsg:'999:59:58'})
      }
    },
    Notification:class {async schedule(){if(options.denied) throw Error(url); notices.push(this.body)}},
    Script:{setShortcutOutput(value){outputs.push(value)}, complete(){completed=true}}
  }
  await vm.runInNewContext('(async()=>{'+source+'\n})()',env)
  assert.ok(completed)
  const text = [...messages,...outputs,...notices].join(' ')
  assert.ok(!text.includes(token) && !text.includes('sessionToken='))
  assert.ok(!source.includes('Pasteboard') && !source.includes('console.'))
  for(const req of calls) {
    assert.equal(req.allowInsecureRequest,false)
    assert.equal(req.method,'GET')
    assert.equal(req.timeoutInterval,8)
    if(options.redirect) assert.equal(req.redirectResult,null)
  }
  return {stored,text,secure,outputs,notices,calls:calls.map(r=>r.address)}
}

test('secure enrollment, exact LG calls and parsed remaining time',async()=>{
  const r=await run()
  assert.ok(r.secure)
  assert.equal(r.stored,token)
  assert.deepEqual(r.calls,[url,check+token])
  assert.match(r.text,/999h 59m/)
})

test('weekly run is hands-free and reports a non-sensitive result',async()=>{
  for(const opts of [{auto:true},{parameter:'weekly'}]){
    const r=await run({...opts,saved:token})
    assert.equal(r.secure,false)
    assert.deepEqual(r.calls,[url,check+token])
    assert.equal(r.outputs.length,1)
    assert.deepEqual(r.outputs,r.notices)
  }
})

test('reject unsafe links and invalid cached input without a request',async()=>{
  for(const value of [url.replace('https:','http:'),url.replace('.com/','.com.invalid/'),
    url.replace('.com/','.com@other.invalid/'),url+'#fragment',url+'&extra=1',url+'%00',reset]){
    const r=await run({url:value})
    assert.equal(r.stored,undefined)
    assert.equal(r.calls.length,0)
  }
  assert.equal((await run({auto:true,saved:token+'?foo'})).calls.length,0)
})

test('cancel, forget and retain existing token after failed replacement',async()=>{
  assert.equal((await run({choices:[-1]})).calls.length,0)
  const removed=await run({saved:token,choices:[2]})
  assert.equal(removed.stored,undefined)
  assert.equal(removed.calls.length,0)
  assert.equal((await run({saved:'Old123',choices:[1,0],offline:true})).stored,'Old123')
})

test('reject redirects, non-200, network failure, invalid data and denied renewal',async()=>{
  for(const opts of [{redirect:true},{response:{statusCode:403}},{response:{url:'https://elsewhere.invalid/'}},
    {offline:true},{reset:'not json'},{reset:{result:'failed',errorMsg:url}},{reset:{success:true}}]){
    const r=await run(opts)
    assert.equal(r.stored,undefined)
    assert.equal(r.calls.length,1)
    assert.match(r.text,/unconfirmed/)
  }
})

test('alert on unverified or short timer without printing the server response',async()=>{
  for(const check of [{...accepted,errorMsg:'24:00:00'}, {...accepted,errorMsg:'999:70:22'},
    {...accepted,errorMsg:url},{result:'failed',errorMsg:'999:59:50'}]){
    const r=await run({saved:token,auto:true,check})
    assert.match(r.notices[0],/EXTEND/)
  }
})

test('missing settings and inaccessible keychain give actionable warnings',async()=>{
  for(const opts of [{auto:true},{auto:true,locked:true,saved:token,denied:true}]){
    const r=await run(opts)
    assert.equal(r.calls.length,0)
    assert.match(r.outputs[0],/Scriptable.*EXTEND/)
  }
})
