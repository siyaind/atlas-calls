import {test} from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import association from '../web/api/association.mjs'

test('wallet association serves exact JSON bytes and follows the Android package',()=>{
  const read=path=>readFileSync(new URL('../'+path,import.meta.url),'utf8')
  const config=JSON.parse(read('web/vercel.json'))
  const path='/.well-known/assetlinks.json'
  assert.equal(config.rewrites.find(r=>r.source===path)?.destination,'/api/association')
  assert.ok(read('web/.vercelignore').split(/\r?\n/).includes('public'+path))
  const headers={}
  let response
  association({method:'GET'},{setHeader:(k,v)=>{headers[k.toLowerCase()]=v},end:b=>{response=b}})
  assert.equal(headers['content-type'],'application/json')
  assert.ok(Buffer.isBuffer(response))
  assert.deepEqual(JSON.parse(response),JSON.parse(read('web/public'+path)))
  const [{target}]=JSON.parse(response)
  assert.equal(target.namespace,'android_app')
  assert.equal(target.package_name,read('mobile/app/build.gradle.kts').match(/applicationId = "([^"]+)"/)[1])
  assert.match(target.sha256_cert_fingerprints[0],/^(?:[0-9A-F]{2}:){31}[0-9A-F]{2}$/)
})
