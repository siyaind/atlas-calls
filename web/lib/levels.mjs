// A candidate needs two separated turns within 0.5%. Use sampled prices,
// never the current endpoint as a confirmed peak or trough.
export function levels(points,spot,side){
  if(!Array.isArray(points)||points.length<12||!Number.isFinite(spot)||spot<=0)return null
  const sign=side==='support'?1:-1
  const pivots=[]
  for(let i=2;i<points.length-2;i++){
    const value=points[i]
    if(sign*(spot-value)<=0)continue
    const window=points.slice(i-2,i+3)
    if(window.every(x=>Number.isFinite(x)&&x>0&&sign*(x-value)>=0)
      &&sign*(points[i-1]-value)>0&&sign*(points[i+1]-value)>0)pivots.push({i,value})
  }
  const zones=[]
  for(const pivot of pivots){
    const touches=pivots.filter(x=>x.value>=pivot.value&&x.value<=pivot.value*1.005)
      .reduce((a,x)=>{if(!a.length||x.i-a.at(-1).i>=4)a.push(x);return a},[])
    if(touches.length<2)continue
    const prices=touches.map(x=>x.value)
    const low=Math.min(...prices),high=Math.max(...prices)
    const edge=side==='support'?low:high
    if(points.slice(touches.at(-1).i+1).some(x=>sign*(x-edge)<0))continue
    zones.push({low,high,touches:prices.length,distance:Math.abs((side==='support'?high:low)-spot)})
  }
  return zones.sort((a,b)=>a.distance-b.distance||b.touches-a.touches)[0]||null
}

export const money=x=>'$'+x.toLocaleString('en-US',x>=10?{maximumFractionDigits:2}:{maximumSignificantDigits:5})


// Chart and Ask share the same turning points. Use the observed span rather
// than extrapolating a full week from a recently launched token.
export function chartAnalysis(chart,range,now=Date.now()){
  const days=['1','7','30','90'].includes(range)?Number(range):1
  const {points:p,times:t,price}=chart
  if(!Number.isFinite(price)||price<=0||!Array.isArray(p)||!Array.isArray(t)||p.length<12||p.length!==t.length||
     p.some((v,i)=>!Number.isFinite(v)||v<=0||!Number.isFinite(t[i])||t[i]<=0||i&&t[i]<=t[i-1]))
    return {text:'Too few reliable price samples to identify a trend or repeated levels.'}
  const last=t.at(-1)
  if(last>now+300000||last<now-(days===1?1:days===7?4:48)*3600000)return {text:'Recent chart samples unavailable.'}
  const asOf=new Date(last).toLocaleString('en-GB',{day:'numeric',month:'short',hour:'2-digit',minute:'2-digit',timeZone:'UTC'})+' UTC'
  const high=Math.max(price,...p),low=Math.min(price,...p)
  const change=100*(price/p[0]-1)
  const observed=last-t[0]
  const span=observed>=days*86400000*.9?(days===1?'24 hours':days+' days'):'the available '+Math.max(1,Math.round(observed/3600000))+' hours'
  const trend=Math.abs(change)<.005?'Flat':(change<0?'Down ':'Up ')+Math.abs(change).toFixed(2)+'%'
  const text=[trend+' over '+span+'.']
  if(high>low){
    const loc=(price-low)/(high-low)
    text.push('Price is '+(loc>=.75?'in the upper quarter of':loc<=.25?'in the lower quarter of':'near the middle of')+' the '+money(low)+'–'+money(high)+' range.')
    if(price<high*.98)text.push('It is '+((1-price/high)*100).toFixed(1)+'% below the period high.')
  }
  const result={asOf,change,low,high}
  for(const side of ['support','resistance']){
    const zone=levels(p,price,side)
    if(zone){
      const l=money(zone.low),h=money(zone.high)
      result[side]={...zone,label:l===h?l:l+'–'+h}
    }
  }
  if(!result.support&&!result.resistance)text.push('No repeated levels in this window.')
  return {...result,text:text.join(' ')}
}
