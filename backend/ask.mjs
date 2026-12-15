import {levels,money} from './levels.mjs'
export {levels} from './levels.mjs'
// Read-only. Only the resolved asset goes to the data provider.
import {cg,fail} from './data.mjs'
import {handle as research} from './research.mjs'

const aliases=new Map([['sol','solana'],['eth','ethereum'],['btc','bitcoin']])
const support=/\b(?:supports?|suport|suppport|floor|demand zone)\b/
const resistance=/\b(?:resistances?|resistences?|resist|ceiling|supply zone)\b/
const both=/\b(?:s\s*(?:\/|&)\s*r|sr|key levels?|levels)\b/
const filler=new Set(('i a want to the for me how do does my find near nearest nearby price prices show where are is what whats and or please can you tell of on at in now buy buying sell selling entry exit chart today week weekly daily this last days day day7 level key zone zones demand supply token coin usd us dollars').split(' '))
const clean=s=>s.normalize('NFKC').toLowerCase().trim()

export function parse(query,catalog){
  const s=clean(query).replace(/what['’]s/g,'whats')
  const fields=[]
  if(support.test(s)||both.test(s))fields.push('support')
  if(resistance.test(s)||both.test(s))fields.push('resistance')
  if(!fields.length)return {ask:'Do you want the price, support or resistance?'}
  if(/\b(?:alert|notify|order|execute|swap|stop loss|don['’]?t|not|without|except)\b/.test(s))
    return {ask:'Do you want to see chart levels only?'}
  if(/\b\d+\s*(?:h|m|hours?|minutes?|months?)\b/.test(s)||
     [...s.matchAll(/\b(\d+)[ -]*(?:d|days?)\b/g)].some(v=>!['1','7','30'].includes(v[1])))
    return {ask:'I can check a 1-day, 7-day or 30-day history. Which one?'}
  const days=/\b(?:today|1d|1[ -]day)\b/.test(s)?'1':/\b(?:30d|30[ -]days|month)\b/.test(s)?'30':'7'
  const words=s.replace(/\bs\s*(?:\/|&)\s*r\b/g,' ').match(/\$?[\p{L}\p{N}]+/gu)||[]
  const names=words.filter(w=>!filler.has(w)&&!support.test(w)&&!resistance.test(w)&&!both.test(w)&&
    !/^(?:sr|month|1d|7d|30d|\d+)$/.test(w)).map(w=>w.replace(/^\$/,''))
  const phrase=names.join(' ')
  if(!phrase)return {ask:'Which token should I check?'}
  const exact=catalog.filter(a=>clean(a.name)===phrase||clean(a.symbol)===phrase)
  const native=exact.find(a=>a.id===aliases.get(phrase))
  if(!native&&exact.length!==1)return exact.length?
    {ask:'Which '+phrase.toUpperCase()+' do you mean?',choices:exact.map(a=>a.id)}:
    {ask:'Which single token should I check? Enter its name or ticker.'}
  const asset=native||exact[0]
  return {intent:'chart_levels',asset,fields,days,context:/\b(?:buy|buying|entry)\b/.test(s)?'buy':'research'}
}

export function answer(plan,chart){
  if(plan.ask)return plan.ask
  const {price,points,times}=chart
  if(!Number.isFinite(price)||price<=0||!Array.isArray(points)||points.length<12||
     points.some(p=>!Number.isFinite(p)||p<=0)||times?.length!==points.length||
     times.some((t,i)=>!Number.isFinite(t)||(i&&t<=times[i-1])))return 'Insufficient chart data.'
  const last=times.at(-1)
  if(last>Date.now()+300000||Date.now()-last>(plan.days==='1'?30:180)*60000)return 'Recent chart data unavailable.'
  const lines=[plan.asset.name+' ('+plan.asset.symbol.toUpperCase()+') · '+money(price)+' · '+plan.days+'-day history']
  for(const field of plan.fields){
    const zone=levels(points,price,field)
    const label=field==='support'?'Possible support':'Possible resistance'
    lines.push(zone?label+' near '+money(zone.low)+(money(zone.high)===money(zone.low)?'':'–'+money(zone.high))+
      ' ('+zone.touches+(field==='support'?' rebounds).':' pullbacks).'):'No repeated '+field+' found in this window.')
  }
  const stamp=new Date(last).toLocaleString('en-GB',{day:'numeric',month:'short',hour:'2-digit',minute:'2-digit',timeZone:'UTC'})
  return [...lines,'CoinGecko · '+stamp+' UTC'].join('\n')
}

export async function ask(query,provider=cg){
  const catalog=await provider('/coins/list',{},3600)
  const plan=parse(query,catalog)
  if(plan.ask)return {text:plan.ask,...(plan.choices?{rows:catalog.filter(a=>plan.choices.includes(a.id)).slice(0,20).map(asset=>({asset,detail:asset.name+' · '+asset.id}))}:{})}
  const chart=await research({method:'GET',path:'/research',q:{id:plan.asset.id,type:'coin',days:plan.days},cg:provider,fail})
  return {intent:plan.intent,fields:plan.fields,days:plan.days,context:plan.context,text:answer(plan,chart),rows:[{asset:chart.asset}]}
}
