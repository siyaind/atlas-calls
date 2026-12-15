const $=id=>document.getElementById(id),device=crypto.randomUUID()
async function api(path,body){
 const r=await fetch('/api/'+path,{method:body?'POST':'GET',headers:{'x-atlas-device':device,...body&&{'content-type':'application/json'}},body:body?JSON.stringify(body):undefined})
 const d=await r.json()
 if(!r.ok)throw Error(d.error||'Unavailable')
 return d
}
const money=(v,compact=false)=>v==null?'—':v.toLocaleString('en-US',{style:'currency',currency:'USD',notation:compact?'compact':'standard',maximumFractionDigits:!compact&&v<1?9:2})
function change(el,v){
 el.className=v==null?'dim':v<0?'down':'up'
 el.textContent=v==null?'—':(v>=0?'+':'')+v.toFixed(2)+'%'
}
let market,tab='coins',focus={id:'solana',name:'Solana',symbol:'SOL',type:'coin'},timer,seq=0
const iconHosts=new Set(['coin-images.coingecko.com','assets.coingecko.com','assets.geckoterminal.com','static.datapi.jup.ag'])
function assetIcon(container,asset,lazy=true){
 const src=asset.image
 if(src&&container.dataset.source===src&&container.querySelector('img'))return
 container.textContent=(asset.symbol||asset.name||'?').slice(0,2)
 delete container.dataset.source
 if(!src||src.length>750)return
 let url
 try{url=new URL(src)}catch{return}
 if(url.protocol!=='https:'||url.port||url.username||url.password||!iconHosts.has(url.hostname))return
 const img=new Image()
 img.alt=''
 img.referrerPolicy='no-referrer'
 img.decoding='async'
 img.loading=lazy?'lazy':'eager'
 img.onerror=()=>{
  if(img.parentNode!==container)return
  if(img.src===url.href)img.src='/api/icon?url='+encodeURIComponent(src)
  else img.remove()
 }
 img.onload=()=>{
  if(img.parentNode===container){
   img.className='loaded'
   if(container.firstChild!==img)container.firstChild.remove()
  }
 }
 container.dataset.source=src
 container.append(img)
 img.src=url.href
}
function show(rows){
 $('more').hidden=true
 $('rows').replaceChildren()
 if(!rows.length)$('rows').textContent='No matches'
 for(const row of rows){
  const a=row.asset||row,el=document.createElement('button')
  el.className='row'
  el.innerHTML='<span class="coin"></span><span><b></b><br><small></small></span><span></span><span></span>'
  const [logo,title,value,pct]=el.children
  assetIcon(logo,a)
  title.firstChild.textContent=a.symbol
  const location=row.ambiguous?'Multiple assets · Compare':a.network&&a.address?a.network+' · '+a.address.slice(0,5)+'…'+a.address.slice(-5):a.network
  title.lastChild.textContent=[a.name,location].filter(Boolean).join(' · ')
  if(a.address)title.lastChild.title=a.address
  value.textContent=row.price!=null?money(row.price):a.type==='rwa'?'RWA':a.type
  change(pct,row.change)
  el.onclick=()=>row.ambiguous?searchFor(a.symbol):select(a)
  $('rows').append(el)
 }
}
let detailID=0
function select(a){focus=a;detail(true);window.scrollTo({top:0,behavior:'smooth'})}
async function detail(changed=false){
 const current=++detailID
 const a=focus
 if(changed){
  revision++;pair=null;watchState();info('Loading market…');$('summary').textContent='';$('stamp').textContent=''
  $('spot').textContent='—'
  $('delta').textContent=''
  $('plot').replaceChildren()
  $('details').replaceChildren()
  assetIcon($('selected-icon'),a,false)
 }
 $('label').textContent=a.name+' · '+a.symbol
 $('identity').textContent=a.address?[a.network,a.address].filter(Boolean).join(' · '):''
 const {type,id,address='',network=''}=a
 try{
 const d=await api('research?'+new URLSearchParams({type,id,address,network,days:1}))
 if(a!==focus||current!==detailID)return
 $('summary').textContent=d.summary||''
 $('stamp').textContent=d.updated&&Number.isFinite(Date.parse(d.updated))?'CoinGecko · '+new Date(d.updated).toLocaleString():'CoinGecko'
 const resolved=d.asset||a
 $('identity').textContent=resolved.address?[resolved.network,resolved.address].filter(Boolean).join(' · '):resolved.type==='rwa'?'Underlying · '+resolved.id:'CoinGecko · '+resolved.id
 configure(resolved,current)
 assetIcon($('selected-icon'),d.asset?.image?d.asset:a,false)
 $('spot').textContent=money(d.price);change($('delta'),d.change);$('delta').append('  ·  24h')
 const p=(d.points||[]).filter(Number.isFinite),lo=Math.min(...p),hi=Math.max(...p)
 const line=p.map((v,i)=>[i*500/(p.length-1),140-130*(v-lo)/(hi-lo||1)].join(',')).join(' ')
 $('plot').innerHTML=p.length<2?'':'<polyline fill="none" stroke="'+(p.at(-1)<p[0]?'#ff9085':'#82efca')+'" stroke-width="2.4" points="'+line+'"/>'
 $('details').replaceChildren()
 for(const [label,v] of [['Market cap',d.cap],['24h volume',d.volume],['Liquidity',d.liquidity],['24h high',d.high]]){
  if(v==null)continue
  const box=document.createElement('small'),b=document.createElement('b')
  box.textContent=label;b.textContent=money(v,label!=='24h high');box.append(b);$('details').append(box)
 }
 }catch{if(a===focus&&current===detailID){revision++;pair=null;info('Market unavailable');$('summary').textContent='';$('stamp').textContent='';$('spot').textContent='Unavailable';$('plot').replaceChildren();$('details').replaceChildren();$('delta').textContent=''}}
}
const SOL='So11111111111111111111111111111111111111112',USDC='EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'
let pair=null,revision=0,reversed=false,results=[],mode='market'
let saved=[]
try{const records=JSON.parse(localStorage.getItem('atlas-watches')||'[]')
 if(Array.isArray(records))saved=records.filter(x=>typeof x?.symbol==='string').slice(0,100)
}catch{}
const identity=a=>a.type==='token'?[a.network,a.address].join(':'):[a.type,a.id].join(':')
function watchState(){
 const on=saved.some(x=>identity(x)===identity(focus))
 $('watch').setAttribute('aria-pressed',String(on))
 $('watch').textContent=on?'★ Saved':'☆ Save'
}
$('watch').onclick=()=>{
 const next=saved.filter(x=>identity(x)!==identity(focus))
 if(next.length===saved.length)next.unshift(focus)
 if(next.length>100){$('state').textContent='Watchlist full';return}
 try{localStorage.setItem('atlas-watches',JSON.stringify(next))}catch{$('state').textContent='Storage unavailable';return}
 saved=next;watchState()
 if(mode==='saved')openSaved()
}
function info(title,note=''){
 $('swap').hidden=true;$('info').hidden=false
 const h=document.createElement('h3'),p=document.createElement('p')
 h.textContent=title;p.textContent=note
 $('info').replaceChildren(h,p)
}
async function configure(a,current){
 const mint=a.network==='solana'&&a.address?a.address:a.type==='coin'&&a.id==='solana'?SOL:a.type==='coin'&&a.id==='usd-coin'?USDC:''
 if(/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(mint)){
  if(pair?.[0].mint===mint)return
  pair=[{mint,symbol:a.symbol},{mint:mint===USDC?SOL:USDC,symbol:mint===USDC?'SOL':'USDC'}]
  reversed=false
  $('swap').hidden=false;$('info').hidden=true
  $('amount').value=mint===SOL?'0.1':'1'
  $('route-id').textContent='Solana · '+mint
  reset();return
 }
 pair=null;revision++
 if(a.type!=='rwa'){
  info('Market research','No Solana market linked to this listing.')
  return
 }
 info('Issuer comparison','Loading…')
 try{
  const data=await api('rwa/compare?id='+encodeURIComponent(a.id))
  if(current!==detailID)return
  const ref=data.ref
  const stamp=ref?.at?new Date(ref.at).toLocaleString():''
  info('Issuer comparison',ref?.priceUsd?'Reference '+money(ref.priceUsd)+' · '+ref.source+' · '+stamp+(ref.stale?' · Delayed':''):'Reference unavailable')
  for(const item of data.products){
   const b=document.createElement('button'),note=document.createElement('small')
   b.textContent=item.issuer+' · '+item.asset.symbol
   note.textContent=money(item.priceUsd)+' · '+money(item.volume,true)+' volume · '+(item.networks.join(', ')||'Network unavailable')
   b.append(note);b.onclick=()=>select(item.asset);$('info').append(b)
  }
  if(!data.products.length)$('info').append('No listed products')
 }catch{if(current===detailID)info('Issuer data unavailable')}
}
function reset(){
 revision++
 if(!pair)return
 const [from,to]=reversed?[...pair].reverse():pair
 $('pair').textContent=from.symbol+' → '+to.symbol
 $('trade').href='https://jup.ag/swap/'+from.mint+'-'+to.mint
 $('result').textContent='Atlas preview · 0.10% fee · 0.5% slippage'
}
$('reverse').onclick=()=>{reversed=!reversed;reset()}
$('amount').oninput=reset
$('compare').onclick=async()=>{
 if(!pair)return
 const i=++revision,amount=$('amount').value
 const [from,to]=reversed?[...pair].reverse():pair
 if(!/^(?:0|[1-9]\d*)(?:\.\d+)?$/.test(amount)||Number(amount)<=0){$('result').textContent='Invalid amount';return}
 $('result').textContent='Comparing…'
 try{
  const q=await api('swap/quote',{inputMint:from.mint,outputMint:to.mint,amount,slippageBps:50,split:true,preview:true})
  if(i!==revision)return
  if(q.inputMint!==from.mint||q.outputMint!==to.mint||q.amount!==amount||q.chain!=='solana-mainnet'||q.expires<=Date.now())throw Error('Refresh quote')
  $('result').replaceChildren()
  for(const [index,r] of q.routes.entries()){
   const row=document.createElement('div'),venue=document.createElement('span'),amountOut=document.createElement('b')
   row.className='route'
   venue.textContent=(index===0?(q.routes.length===1?'Quote · ':q.edge==='0'?'Tied · ':'Best quote · '):'')+r.provider
   amountOut.textContent=r.output+' '+to.symbol
   row.append(venue,amountOut)
   if(index===0){
    const minimum=document.createElement('small')
    minimum.textContent='Minimum received '+r.minimum+' '+to.symbol
    row.append(minimum)
   }
   $('result').append(row)
  }
  const charge=document.createElement('div')
  charge.className='charge'
  charge.textContent='Atlas fee included · '+q.fee+' '+(q.feeOnOutput?to.symbol:from.symbol)
  $('result').append(charge)
  if(q.reason&&q.reason!=='Wallet required'){const note=document.createElement('small');note.textContent=q.reason;$('result').append(note)}
  setTimeout(()=>{if(i===revision)$('result').textContent='Quotes expired'},Math.max(0,q.expires-Date.now()))
 }catch(e){if(i===revision)$('result').textContent=e.message}
}
function switchMode(next){
 seq++;clearTimeout(timer);mode=next
 $('brief').hidden=true;$('brief').textContent=''
 $('state').textContent='';$('more').hidden=true
 for(const [id,key] of [['coins','coins'],['assets','rwas'],['saved','saved']])$(id).classList.toggle('active',next==='market'?tab===key:next===key)
}
function openSaved(){
 switchMode('saved');$('search').value=''
 const prices=new Map([...(market?.coins||[]),...(market?.rwas||[])].map(r=>[identity(r.asset),r]))
 show(saved.map(a=>prices.get(identity(a))||a))
 if(!saved.length)$('rows').textContent='No saved markets'
}
$('saved').onclick=openSaved
async function load(){
 try{market=await api('today');if(mode==='market')show(market[tab]||[]);else if(mode==='saved')openSaved()}catch{if(!market&&mode==='market')$('rows').textContent='Markets unavailable'}
}
for(const key of ['coins','rwas']){
 $(key==='coins'?'coins':'assets').onclick=()=>{tab=key;switchMode('market');$('search').value='';show(market?.[tab]||[])}
}
async function searchPage(q,i){
 $('more').hidden=true
 try{
  const hits=await api('search?q='+encodeURIComponent(q)+'&offset='+results.length)
  if(i!==seq)return
  results.push(...hits.assets);show(results);$('more').hidden=!hits.more
 }catch{if(i===seq)$('state').textContent='Search unavailable'}
}
function searchFor(q){
 $('search').value=q;switchMode(q?'search':'market');results=[]
 if(!q)return show(market?.[tab]||[])
 $('rows').textContent='Searching…'
 const i=seq
 timer=setTimeout(()=>searchPage(q,i),360)
}
$('more').onclick=()=>searchPage($('search').value.trim(),seq)
$('search').oninput=()=>{const raw=$('search').value;searchFor(raw.trim());$('search').value=raw}
$('paste').onclick=()=>{$('scan-box').hidden=false;$('passage').focus()}
$('cancel').onclick=()=>{$('scan-box').hidden=true;$('passage').value=''}
$('scan').onclick=async()=>{
 const text=$('passage').value.trim()
 if(!text)return
 switchMode('scan');$('search').value='';$('rows').textContent='Scanning…'
 const i=seq
 try{
  const d=await api('scan',{text})
  if(i!==seq)return
  const symbols=new Set(d.ambiguousSymbols)
  show(d.assets.map(a=>symbols.has(a.symbol)&&!a.address?{symbol:a.symbol,name:'',type:'',ambiguous:true}:a))
  if(text.length>75)api('brief',{text}).then(r=>{
   if(i===seq){$('brief').textContent=r.mode+' · '+r.answer;$('brief').hidden=false}
  }).catch(()=>{})
  $('cancel').click()
 }catch{if(i===seq)$('rows').textContent='Scan unavailable'}
}
load();detail(true);setInterval(()=>{if(!document.hidden){load();detail()}},60000)
