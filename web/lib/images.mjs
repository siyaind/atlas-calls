import {validId} from './data.mjs'

// Keep this proxy restricted to the three providers' own image paths. Never
// follow a token metadata URL to an unrelated host, even via a redirect.
const coin=/^https:\/\/(?:coin-images|assets)\.coingecko\.com\/(?:coins|rwas|assets|tokens)\/images\/\d+\/(?:small|thumb|large|standard)\/([^/?#\\]+)(?:\?\d+)?$/
const terminal=/^https:\/\/assets\.geckoterminal\.com\/[A-Za-z0-9_-]{20,90}$/
const jupiter=/^https:\/\/static\.datapi\.jup\.ag\/token-icons\/[a-f0-9]{64}\.webp$/
export function trustedImage(source) {
  if(typeof source!=='string'||source.length>750||/[\u0000-\u001f\u007f]/.test(source))return false
  if(terminal.test(source)||jupiter.test(source))return true
  const file=coin.exec(source)?.[1]
  if(!file||/%(?:2f|5c)/i.test(file))return false
  const path=new URL(source).pathname
  return path.split('/').length===6 && !path.endsWith('/')
}

export function imageOf(row) {
  const image=row?.image
  return [image?.small,image,image?.large,row?.large,row?.image_url,row?.logo_url,row?.icon,
    image?.thumb,row?.thumb].find(trustedImage)||''
}

// The directory/list APIs omit images. Hydrate just the visible page in
// one request per asset class, always by provider ID, never by ticker.
export async function fillImages(cg,assets) {
  const missing=assets.filter(a=>!trustedImage(a.image)&&validId(a.id))
  if(!missing.length)return
  const batch=async kind=>{
    const rows=missing.filter(a=>(a.type==='rwa')===(kind==='rwas'))
    if(!rows.length)return
    const ids=[...new Set(rows.map(a=>a.id))].slice(0,120).sort()
    const query={ids:ids.join(','),per_page:ids.length}
    if(kind==='coins')query.vs_currency='usd'
    else query.include_non_tokenized=true
    const data=await cg('/'+kind+'/markets',query,3600)
    const images=new Map(data.map(row=>[row.id,imageOf(row)]))
    return {rows,images}
  }
  // A provider outage must not delay usable search or portfolio data for
  // the full market-data timeout. Ignore late replies, keeping results stable.
  let timer
  const deadline=new Promise(resolve=>{timer=setTimeout(resolve,2000)})
  try {
    await Promise.all(['coins','rwas'].map(async kind=>{
      const data=await Promise.race([batch(kind).catch(()=>null),deadline])
      if(!data)return
      for(const a of data.rows)if(data.images.get(a.id))a.image=data.images.get(a.id)
    }))
  } finally {clearTimeout(timer)}
}

const cache=new Map()
const pending=new Map()
export async function thumbnail(source) {
  if(!trustedImage(source))return
  const prior=cache.get(source)
  if(prior && prior.expires>Date.now())return prior
  if(pending.has(source))return pending.get(source)
  const work=download(source)
  pending.set(source,work)
  try{return await work}finally{pending.delete(source)}
}
async function download(source) {
  const response=await fetch(source,{signal:AbortSignal.timeout(5500),redirect:'error'})
  const mime=response.headers.get('content-type')?.split(';')[0].trim().toLowerCase()
  if(!response.ok||!['image/png','image/jpeg','image/webp','image/avif','image/gif'].includes(mime)){
    await response.body?.cancel()
    return
  }
  const chunks=[]
  let bytes=0
  for await(const part of response.body){
    bytes+=part.length
    if(bytes>300000)return
    chunks.push(part)
  }
  const value={data:Buffer.concat(chunks),mime,expires:Date.now()+86400000}
  if(cache.size>=160)cache.delete(cache.keys().next().value)
  cache.set(source,value)
  return value
}
