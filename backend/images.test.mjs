import test from 'node:test'
import assert from 'node:assert/strict'
import {fillImages,imageOf,thumbnail,trustedImage} from './images.mjs'
import {handle} from './research.mjs'
import {handle as swap,SOL} from './swap.mjs'

const coin='https://coin-images.coingecko.com/coins/images/4128/large/solana.png?1718769756'
const gt='https://assets.geckoterminal.com/lztstl4hsiurvhwj8dle33qm9r14'
const jup='https://static.datapi.jup.ag/token-icons/'+'a'.repeat(64)+'.webp'
const sol={name:'Solana',id:'solana',symbol:'sol'}

test('logo sources require a trusted host and valid provider path',()=>{
  for(const url of [coin,gt,jup,coin.replace('coin-images','assets')])assert.ok(trustedImage(url))
  for(const url of [null,{},coin.replace('https','http'),coin.replace('.com/','.com.example/'),
    coin.replace('solana.png','%2e%2e'),coin.replace('solana.png','%2fadmin'),
    gt+'?to=https://example.org/',gt+'/x',jup.replace('.webp','.svg'),jup+'\n'])assert.equal(trustedImage(url),false)
  assert.equal(imageOf({image:{small:coin}}),coin)
  assert.equal(imageOf({image_url:'https://example.org/logo.png',thumb:coin}),coin)
})

test('thumbnail deduplicates requests, disables redirects and refuses non-raster or oversized files',async t=>{
  const fetch=t.mock.method(globalThis,'fetch',async (url,options)=>{
    assert.equal(options.redirect,'error')
    return new Response(url===coin?new Uint8Array(300001):new Uint8Array(20),
      {headers:{'content-type':url===gt?'image/svg+xml':'image/webp'}})
  })
  assert.equal(await thumbnail('https://example.org/logo.png'),undefined)
  assert.equal(fetch.mock.callCount(),0)
  const [one,two]=await Promise.all([thumbnail(jup),thumbnail(jup)])
  assert.equal(one,two)
  assert.equal(one.mime,'image/webp')
  assert.equal(fetch.mock.callCount(),1)
  assert.equal(await thumbnail(gt),undefined)
  assert.equal(await thumbnail(coin),undefined)
})

test('missing images use one lookup per class by ID, including un-tokenized RWA references',async()=>{
  const assets=[{type:'coin',id:'abc',symbol:'ABC'},{type:'coin',id:'other',symbol:'ABC'},
    {type:'token',id:'abc',symbol:'ABC'},{type:'rwa',id:'abc',symbol:'ABC'},
    {type:'token',id:'',symbol:'ABC'},{type:'coin',id:'intact',image:coin}]
  const queries=[]
  await fillImages(async (path,q)=>{
    queries.push([path,q.ids,q.include_non_tokenized])
    return [{id:'abc',image:path==='/rwas/markets'?gt:jup}]
  },assets)
  assert.deepEqual(queries,[['/coins/markets','abc,other',undefined],['/rwas/markets','abc',true]])
  assert.deepEqual(assets.map(a=>a.image),[jup,undefined,jup,gt,undefined,coin])
  await fillImages(async()=>{throw Error('No provider')},assets)
  assert.equal(assets[1].image,undefined)
})

test('exact ticker matches prioritize ranked assets and retain directory images',async()=>{
  const another={id:'another',name:'Another',symbol:'sol'}
  const cg=async (path,q)=>{
    if(path==='/search')return {coins:[another,sol]}
    if(path==='/coins/markets')return q.ids?[{...another,image:gt}]:[{...sol,image:coin}]
    return []
  }
  const r=await handle({path:'/search',method:'GET',q:{q:'SOL'},cg})
  assert.deepEqual(r.assets.map(x=>[x.id,x.image]),[['solana',coin],['another',gt]])
})

test('scan flags PEPE duplicates and preserves both explicit mint identities',async()=>{
  const second='A'.repeat(35)
  const cg=async (path,q)=>{
    if(path==='/coins/list')return [
      {id:'pepe',name:'Pepe',symbol:'PEPE'},
      {id:'other-pepe',name:'Other',symbol:'pepe'},sol]
    if(path==='/onchain/search/pools')return {included:[{type:'token',id:'solana_'+q.query,
      attributes:{symbol:'XYZ',address:q.query,name:'Token',image_url:gt}}]}
    return []
  }
  const r=await handle({path:'/scan',method:'POST',body:{text:'$PEPE $SOL '+SOL+' '+second},cg})
  assert.deepEqual(r.ambiguousSymbols.sort(),['PEPE','XYZ'])
  assert.deepEqual(r.assets.filter(a=>a.type==='token').map(a=>a.address),[SOL,second])
  assert.equal(r.assets.filter(a=>a.symbol==='PEPE').length,1)
})

test('swap asset metadata includes trusted Jupiter icons',async t=>{
  t.mock.method(globalThis,'fetch',async()=>Response.json([{id:SOL,symbol:'SOL',name:'Solana',icon:jup}]))
  const r=await swap({method:'GET',path:'/swap/assets',q:{q:'SOL'}})
  assert.equal(r.items[0].image,jup)
})
