// A local nearest-neighbour regressor for the downside seen in successful
// simulations. No wallet identity, transaction, raw quote or signature is stored.
export function init(db) {
  db.exec(`CREATE TABLE IF NOT EXISTS route_samples (
    pair TEXT, venue TEXT, at INTEGER, size REAL, impact REAL, hops INTEGER, loss REAL,
    PRIMARY KEY(pair,venue,at))`)
}
export function predict(history, sample) {
  const distance = x => Math.abs(x.size-sample.size) +
    Math.abs(x.impact-sample.impact) + Math.abs(x.hops-sample.hops)*0.25
  const near = history.map(x=>[distance(x),x.loss]).filter(([d])=>d<=1.5)
    .sort((a,b)=>a[0]-b[0]).slice(0,12)
  if (near.length < 5) return null
  let weight=0, total=0
  for (const [d,loss] of near) {
    const w=1/(0.1+d)
    weight+=w
    total+=w*loss
  }
  return total/weight
}
export function learn(db, params, routes, adaptive, now=Date.now()) {
  const usable=routes.filter(r=>r.ready)
  if (!db || !usable.length) return 'Best quote · no simulation history for this trade'
  const pair=params.inputMint+'/'+params.outputMint
  // At most one observation per minute and venue on this pair.
  const bucket=Math.floor(now/60000)
  const size=Math.log10(Number(params.amount))
  const keep=bucket-7*1440
  db.prepare('DELETE FROM route_samples WHERE at<?').run(keep)
  const forecasts=usable.map(r=>{
    const sample={size,impact:r.impact,hops:r.hops}
    const rows=db.prepare('SELECT size,impact,hops,loss FROM route_samples WHERE pair=? AND venue=? AND at<? ORDER BY at DESC LIMIT 250').all(pair,r.provider,bucket)
    const shortfall=r.output>r.ready.received?r.output-r.ready.received:0n
    const loss=Number(shortfall*1000000n/r.output)
    db.prepare('INSERT OR IGNORE INTO route_samples VALUES (?,?,?,?,?,?,?)').run(pair,r.provider,bucket,size,r.impact,r.hops,loss)
    return predict(rows,sample)
  })
  if(!adaptive || usable.length<2 || forecasts.some(f=>f===null))return 'Best quote · learning from simulations'
  usable.forEach((r,i)=>{
    const estimate=r.output*(1000000n-BigInt(Math.round(forecasts[i])))/1000000n
    r.forecast=estimate<r.floor?r.floor:estimate
  })
  return 'Adaptive · estimated from past simulations'
}
