// Reviewed first-party announcements. Each date belongs to the listed company,
// never the token issuer. No historical extrapolation or vendor web scraping.
const checked='2026-12-15'
const schedule=new Map([
 ['micron-technology',['MU','Micron Technology','https://investors.micron.com/news/press-release/2026/Micron-Technology-to-Report-Fiscal-First-Quarter-Results-on-December-17-2026/','',['2026-12-17']]],
 ['nike',['NKE','Nike','https://investors.nike.com/news-events/press-releases/detail/580/nike-inc-announces-second-quarter-fiscal-2027-earnings-and-conference-call','After close',['2026-12-17']]],
 ['accenture',['ACN','Accenture','https://newsroom.accenture.com/news/2026/accenture-to-announce-first-quarter-fiscal-2027-results','Before open',['2026-12-17']]],
 ['asml-holding-nv',['ASML','ASML Holding NV','https://ourbrand.asml.com/asset/468514ab-2a25-42be-a284-1560ebebcb6a/Stat#page=25','',['2027-01-27']]],
 ['bank-of-america',['BAC','Bank of America','https://newsroom.bankofamerica.com/content/newsroom/press-releases/2026/03/bank-of-america-announces-fourth-quarter-2026-and-quarterly-2027','Before open',['2027-01-15','2027-04-14','2027-07-14','2027-10-13','2028-01-14']]],
 ['morgan-stanley',['MS','Morgan Stanley','https://www.morganstanley.com/press-releases/morgan-stanley-schedules-4q-and-fy-2026-investor-call','Before open',['2027-01-14']]],
 ['jpmorgan-chase',['JPM','JPMorgan Chase','https://jpmorganchaseco.gcs-web.com/news-releases/news-release-details/jpmorganchase-announces-conference-calls-review-first-quarter/','Before open',['2027-01-14']]],
 ['citigroup',['C','Citigroup','https://www.citigroup.com/global/investors/events-and-presentations','Earnings call',['2027-01-14']]],
 ['wells-fargo',['WFC','Wells Fargo','https://newsroom.wf.com/news-releases/news-details/2026/Wells-Fargo-Updates-2026-Earnings-Release-Date-Information/default.aspx','Before open',['2027-01-14'],true]],
 ['goldman-sachs',['GS','Goldman Sachs','https://www.goldmansachs.com/pressroom/press-releases/2025/updated-conference-call-number-for-4q25-and-2026-earnings-results','Before open',['2027-01-19']]],
 // Link to primary sources without guessing future dates.
 ['apple',['AAPL','Apple','https://investor.apple.com/']],
 ['amazon',['AMZN','Amazon','https://ir.aboutamazon.com/']],
 ['nvidia',['NVDA','Nvidia','https://investor.nvidia.com/']],
 ['microsoft',['MSFT','Microsoft','https://www.microsoft.com/en-us/Investor/']],
 ['tesla',['TSLA','Tesla','https://ir.tesla.com/']],
 ['amd',['AMD','Advanced Micro Devices','https://ir.amd.com/']],
 ['alphabet-class-a',['GOOGL','Alphabet Class A','https://abc.xyz/investor/']],
 ['alphabet-class-c',['GOOG','Alphabet Class C','https://abc.xyz/investor/']],
 ['meta-platforms',['META','Meta Platforms','https://investor.atmeta.com/']],
 ['netflix',['NFLX','Netflix','https://ir.netflix.net/']],
 ['intel',['INTC','Intel','https://www.intc.com/']],
 ['broadcom',['AVGO','Broadcom','https://investors.broadcom.com/']]
])
const knownSymbols=new Set([...schedule.values()].map(x=>x[0]))
const subsequent=new Map([
 ['jpmorgan-chase',['https://jpmorganchaseco.gcs-web.com/news-releases/news-release-details/jpmorganchase-updates-2027-earnings-release-date-information/',['2027-04-13','2027-07-13','2027-10-12','2028-01-13']]],
 ['wells-fargo',['https://newsroom.wf.com/news-releases/news-details/2026/Wells-Fargo-Announces-2027-Earnings-Release-Date-Information/default.aspx',['2027-04-13','2027-07-13','2027-10-13','2028-01-14']]],
 ['goldman-sachs',['https://www.goldmansachs.com/pressroom/press-releases/2026/conference-call-dates-to-announce-2027-earnings-results',['2027-04-12','2027-07-13','2027-10-12','2028-01-13']]],
 ['citigroup',['https://www.citigroup.com/global/news/press-release/2026/citi-2027-quarterly-earnings-calls',['2027-04-13','2027-07-13','2027-10-12','2028-01-14']]]
])
const iso=ms=>new Date(ms).toISOString().slice(0,10)
const validDate=d=>typeof d==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(d)&&Number.isFinite(Date.parse(d))&&iso(Date.parse(d))===d
export function nextEarnings(rows,symbol,today,until){
 const row=rows.filter(r=>r?.symbol===symbol&&validDate(r.date)&&r.date>=today&&r.date<=until)
   .sort((a,b)=>a.date.localeCompare(b.date))[0]
 if(!row)return null
 const periods=new Map([['bmo','Before open'],['amc','After close'],['dmh','During trading']])
 return {date:row.date,period:periods.get(row.hour)||'',epsEstimate:Number.isFinite(row.epsEstimate)?row.epsEstimate:null}
}

export async function earningsCalendar(stock,ref,read,now=Date.now(),key=process.env.FINNHUB_API_KEY){
 const unsupported={event:null,source:'',url:null,status:'unsupported',coverage:'No verified issuer calendar'}
 const symbol=stock?.symbol?.toUpperCase().replace('.','-')
 if(stock?.asset_type!=='stock'||!symbol||!/^[A-Z]{1,6}(-[AB])?$/.test(symbol))return unsupported
 const issuer=schedule.get(stock.id)
 if(!issuer&&knownSymbols.has(symbol))return unsupported
 if(issuer&&(issuer[0]!==symbol||issuer[1].toLowerCase()!==stock.name?.toLowerCase()))return unsupported
 if(ref && ref.symbol!==symbol)return unsupported
 const from=iso(now),to=iso(now+90*86400000)
 let [,,url,period,dates=[],estimated=false]=issuer||[]
 if(subsequent.has(stock.id)&&dates.at(-1)<from){
   const later=subsequent.get(stock.id)
   url=later[0]
   dates=later[1]
   period='Before open'
 }
 const date=dates.find(d=>validDate(d)&&d>=from&&d<=to)
 const official=date&&{event:{date,period,estimated,epsEstimate:null},status:estimated?'estimated':'scheduled',
   source:issuer[1],url,asOf:checked,coverage:'Issuer announcement · Checked '+checked}
 let fallback
 // Preserve the live calendar when the independently matched exchange quote
 // is available. An issuer announcement outranks a conflicting vendor date.
 if(key&&ref?.symbol===symbol){
   try{
     const address='https://finnhub.io/api/v1/calendar/earnings?'+new URLSearchParams({symbol,from,to})
     const data=await read(address,{'X-Finnhub-Token':key},3600)
     if(!Array.isArray(data?.earningsCalendar))throw Error('No calendar response')
     const event=nextEarnings(data.earningsCalendar,symbol,from,to)
     if(event&&official?.event.date===event.date){
       return {...official,event:{...official.event,epsEstimate:event.epsEstimate},epsSource:'Finnhub'}
     }
     fallback=event?{event:{...event,estimated:true},source:'Finnhub',url:'https://finnhub.io/',status:'estimated',
       coverage:'Provider date · Issuer confirmation unavailable',asOf:from}:
       {event:null,source:'Finnhub',url:url||null,status:'none',coverage:'No Finnhub entry in 90 days'}
   }catch{
     fallback={event:null,source:'Finnhub',url:url||null,status:'unavailable',coverage:'Live earnings calendar unavailable'}
   }
 }
 if(official&&!estimated)return official
 if(fallback?.event)return fallback
 if(official)return official
 if(fallback)return fallback
 if(!issuer)return unsupported
 return {event:null,source:issuer[1],url,status:'unsupported',asOf:checked,coverage:'No verified date in the 90-day issuer snapshot'}
}
