// Serve only CoinGecko-hosted thumbnails to the USB-connected phone.
const cache=new Map()
export async function thumbnail(source) {
  if(!source || source.length>750 || !/^https:\/\/(coin-images|assets)\.coingecko\.com\/(coins|rwas|assets|tokens)\/images\/\d+\/(small|thumb|large|standard)\/[^/?#]+(\?\d+)?$/.test(source)) return
  const url=new URL(source)
  if(url.pathname.includes('\\') || url.pathname.split('/').length!==6)return
  const prior=cache.get(source)
  if(prior && prior.expires>Date.now())return prior
  const response=await fetch(url,{signal:AbortSignal.timeout(5500),redirect:'error'})
  const mime=response.headers.get('content-type')?.split(';')[0]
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
