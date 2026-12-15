// Personal state belongs to this installation so a background worker never
// needs to retain an authenticated wallet session.
import { randomUUID, createHash } from 'node:crypto';
import { fillImages, imageOf } from './images.mjs';

export function init(db) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS daily_assets (
      device TEXT NOT NULL, key TEXT NOT NULL, asset TEXT NOT NULL,
      watched INTEGER NOT NULL DEFAULT 0, quantity REAL,
      PRIMARY KEY(device,key)
    );
    CREATE TABLE IF NOT EXISTS daily_wallet (
      device TEXT PRIMARY KEY, address TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS daily_evm (
      device TEXT PRIMARY KEY, address TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS portfolio_values (
      device TEXT, scope TEXT, bucket INTEGER, observed INTEGER, amount REAL,
      PRIMARY KEY(device,scope,bucket)
    );
    CREATE TABLE IF NOT EXISTS portfolio_snapshots (
      device TEXT, scope TEXT, observed INTEGER, holdings TEXT,
      prior_at INTEGER, prior TEXT, PRIMARY KEY(device,scope)
    );
    CREATE TABLE IF NOT EXISTS daily_alert (
      device TEXT NOT NULL, id TEXT PRIMARY KEY, asset TEXT NOT NULL,
      direction TEXT NOT NULL, target REAL NOT NULL, active INTEGER NOT NULL,
      inside INTEGER NOT NULL DEFAULT 0, checked INTEGER, last REAL, revision INTEGER NOT NULL DEFAULT 0
    );
    CREATE INDEX IF NOT EXISTS daily_alert_device ON daily_alert(device);
    CREATE TABLE IF NOT EXISTS daily_event (
      device TEXT NOT NULL, id TEXT PRIMARY KEY, rule TEXT NOT NULL,
      asset TEXT NOT NULL, direction TEXT NOT NULL, target REAL NOT NULL, price REAL NOT NULL, at INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS daily_event_history ON daily_event(device,at DESC);
  `);
}

function number(value) {
  if (typeof value !== 'number' && (typeof value !== 'string' || !value.trim())) return null;
  return Number.isFinite(Number(value)) ? Number(value) : null;
}

function validateAsset(a, fail) {
  if (!a || !['coin', 'token', 'rwa'].includes(a.type) ||
      typeof a.name !== 'string' || typeof a.symbol !== 'string' ||
      !a.name.trim() || !a.symbol.trim() || a.name.length > 200 || a.symbol.length > 80 ||
      /[\u0000-\u001f]/.test(a.name + a.symbol))
    fail(400, 'Select a valid asset.');
  const out = {name:a.name, symbol:a.symbol, type:a.type};
  for (const field of ['network','address','id']) {
    const s = a[field] ?? '';
    if (typeof s !== 'string' || !/^[\w.:-]{0,200}$/.test(s) || s === '.' || s === '..')
      fail(400,'Check the asset identifier.');
    out[field] = s;
  }
  if (a.type === 'token' ? !out.network || !out.address : !out.id)
    fail(400,'Missing asset identifier.');
  out.image = imageOf(a);
  return out;
}

function key(a) {
  return a.type === 'token' ? JSON.stringify([a.type,a.network,a.address]) : a.type + ':' + a.id;
}

const coin = c => ({id:c.id, symbol:c.symbol.toUpperCase(), name:c.name, type:'coin', image:imageOf(c)});
const marketItem = c => ({
  asset:coin(c), priceUsd:number(c.current_price), change24h:number(c.price_change_percentage_24h),
  rank:c.market_cap_rank, marketCap:number(c.market_cap), volume:number(c.total_volume)
});

async function markets({cg,q,fail}) {
  const view = q.view ?? 'top';
  if (view === 'trending') {
    const {coins} = await cg('/search/trending',{},120);
    return {items:coins.map(({item}) => ({
      asset:coin(item), rank:item.market_cap_rank, priceUsd:number(item.data?.price),
      change24h:number(item.data?.price_change_percentage_24h?.usd)
    }))};
  }
  const page = Number(q.page ?? 1);
  if (!['top','volume','solana'].includes(view) || !Number.isInteger(page) || page < 1 || page > 1000)
    fail(400,'Unknown market page.');
  const query = {vs_currency:'usd',order:view==='volume'?'volume_desc':'market_cap_desc',page,per_page:40};
  if (view === 'solana') query.category = 'solana-ecosystem';
  const rows = await cg('/coins/markets',query,60);
  return {items:rows.map(marketItem),page,more:rows.length === query.per_page};
}

// Bound work on a saved list and batch listed coins so a single watchlist
// does not consume one provider request per asset every 15 minutes.
async function quotes(ctx,assets) {
  const unique = new Map(assets.map(a=>[key(a),a]));
  const ids = [...unique.values()].filter(a=>a.type==='coin').map(a=>a.id);
  const prices = new Map();
  if (ids.length > 1 || (ctx.path==='/watchlist' && ids.length)) {
    try {
      const data = await ctx.cg('/simple/price',{ids:ids.sort().join(','),vs_currencies:'usd',include_24hr_change:true},45);
      for (const id of ids) {
        const usd = number(data[id]?.usd);
        if (usd > 0) {
          prices.set('coin:'+id,{priceUsd:usd, change24h:number(data[id].usd_24h_change)});
          unique.delete('coin:'+id);
        }
      }
    } catch { /* Fall through to individual asset lookup. */ }
  }
  const pending = [...unique.entries()];
  await Promise.all(Array.from({length:Math.min(4,pending.length)},async()=>{
    while (pending.length) {
      const [k,a] = pending.pop();
      try {
        if (ctx.path==='/watchlist' && a.type==='rwa') {
          const data=await ctx.cg('/rwas/'+a.id,{tokenized_market_data:true},30);
          const quote=data.tokenized_market_data;
          if(number(quote?.current_price)>0){
            prices.set(k,{priceUsd:number(quote.current_price),change24h:number(quote.price_change_percentage_24h)});
            continue;
          }
        }
        if (ctx.path==='/watchlist' && a.type==='token') {
          const data=await ctx.cg('/onchain/networks/'+a.network+'/tokens/'+a.address,{},15);
          const quote=data.data?.attributes;
          if(number(quote?.price_usd)>0){
            prices.set(k,{priceUsd:number(quote.price_usd),change24h:number(quote.price_change_percentage?.h24)});
            continue;
          }
        }
      } catch { /* Retain the ordinary quote fallback when metadata is unavailable. */ }
      try {
        const usd = number((await ctx.price(a)).usd);
        if (usd > 0) prices.set(k,{priceUsd:usd});
      } catch { /* Unknown quotes remain unavailable, never zero. */ }
    }
  }));
  return prices;
}

export const EVM = ['eth','base','bsc','polygon_pos','arbitrum','optimism','avax','stable','robinhood','linea','arc','monad','unichain','zksync','world-chain','hyperevm'];

function walletPosition(b,network) {
  const quantity = number(b.balance) ?? (number(b.balance_raw) !== null && Number.isInteger(b.decimals)
    ? number(b.balance_raw) / 10 ** b.decimals : null);
  const priceUsd = number(b.price_usd);
  const native = b.token_type==='native';
  const id=b.coingecko_coin_id || (native && network==='solana'?'solana':'');
  const asset = {
    id, symbol:b.symbol || (id==='solana'?'SOL':network.toUpperCase()),
    name:b.name || (id==='solana'?'Solana':b.address), network,image:imageOf(b),
    type:native&&id?'coin':'token',address:native&&id?'':b.address
  };
  return {asset,network,quantity,priceUsd,source:'wallet',valueUsd:number(b.value_usd) ??
    (quantity !== null && priceUsd !== null ? quantity*priceUsd : null)};
}

export async function walletHoldings(ctx, address, networks) {
  if (!address) return {positions:[]};
  const positions = [];
  const seen = new Set();
  let totalCount = 0;
  try {
    for (let page=1;page<=5;page++) {
      const res = await ctx.cg('/onchain/wallets/'+address+'/balances',{networks:networks.join(','),sort:'value_usd_desc',page,per_page:100},60);
      const data = res.data.attributes;
      for(const b of data.balances) {
        const network=b.network || (networks.length===1?networks[0]:null);
        if(!networks.includes(network))throw Error('Unexpected chain');
        const identity=network+':'+(b.token_type==='native'?'native':b.address);
        if(seen.has(identity))continue;
        seen.add(identity);
        positions.push(walletPosition(b,network));
      }
      totalCount = number(data.total_holdings) ?? positions.length;
      if (positions.length >= totalCount || data.balances.length === 0) break;
    }
  } catch {
    return {positions,warning:'Wallet sync unavailable or incomplete'};
  }
  return {positions, warning:totalCount>positions.length ? 'Total includes '+positions.length+' of '+totalCount+' wallet assets' : ''};
}

// Compare two complete observations in the same wallet scope. The opening
// quantity receives the observed price move. Net quantity changes are valued
// at the closing price, or the opening value if the position disappeared.
// This reconciles to the change in value and is not realized trading P&L.
function attribution(db,device,scope,now,positions,totalUsd) {
  if(positions.some(p=>!(p.quantity>0) || !Number.isFinite(p.quantity) || !Number.isFinite(p.valueUsd)))return;
  const identity=p=>JSON.stringify([p.source,p.network||'',key(p.asset)]);
  const current=positions.map(p=>[identity(p),p.quantity,p.valueUsd]).sort(([a],[b])=>a<b?-1:a>b?1:0);
  if(new Set(current.map(([id])=>id)).size!==current.length)return;
  const encoded=JSON.stringify(current);
  const last=db.prepare('SELECT * FROM portfolio_snapshots WHERE device=? AND scope=?').get(device,scope);
  if(!last && !current.length)return;
  const repeated=last?.holdings===encoded;
  const prior=repeated?last.prior:last?.holdings;
  const since=repeated?last.prior_at:last?.observed;
  if(!repeated){
    db.prepare('INSERT OR REPLACE INTO portfolio_snapshots VALUES(?,?,?,?,?,?)')
      .run(device,scope,now,encoded,since??null,prior??null);
    db.prepare('DELETE FROM portfolio_snapshots WHERE device=? AND observed<?').run(device,now-366*86400000);
  }
  if(!prior || since>now)return;
  const opening=JSON.parse(prior);
  const previous=new Map(opening.map(([id,q,v])=>[id,{q,v}]));
  const impacts=new Map();
  let marketUsd=0;
  for(const p of positions){
    const old=previous.get(identity(p));
    if(!old)continue;
    const effect=old.q*(p.valueUsd/p.quantity-old.v/old.q);
    if(!Number.isFinite(effect))return;
    const id=key(p.asset);
    const impact=impacts.get(id)??{asset:p.asset,marketUsd:0};
    impact.marketUsd+=effect;
    impacts.set(id,impact);
    marketUsd+=effect;
  }
  const delta=totalUsd-opening.reduce((sum,[,,value])=>sum+value,0);
  const drivers=[...impacts.values()].filter(row=>row.marketUsd!==0)
    .sort((a,b)=>Math.abs(b.marketUsd)-Math.abs(a.marketUsd));
  return {since,marketUsd,balanceUsd:delta-marketUsd,drivers};
}

export async function portfolio(ctx) {
  const {db,device,wallet} = ctx;
  const watch = db.prepare('SELECT address FROM daily_wallet WHERE device=?').get(device)?.address || '';
  const address = watch || wallet || '';
  const evm = db.prepare('SELECT address FROM daily_evm WHERE device=?').get(device)?.address || '';
  const requests=[walletHoldings(ctx,address,['solana'])];
  if(evm)for(let i=0;i<EVM.length;i+=4)requests.push(walletHoldings(ctx,evm,EVM.slice(i,i+4)));
  const rows = db.prepare('SELECT asset,quantity FROM daily_assets WHERE device=? AND quantity IS NOT NULL').all(device)
    .map(r=>({asset:JSON.parse(r.asset), quantity:r.quantity}));
  const [prices, ...synced] = await Promise.all([quotes(ctx,rows.map(r=>r.asset)),...requests]);
  const incomplete=synced.some(s=>s.warning);
  const positions = rows.map(({asset,quantity})=>{
    const priceUsd = prices.get(key(asset))?.priceUsd ?? null;
    return {asset, quantity, source:'manual', priceUsd, valueUsd:priceUsd===null?null:priceUsd*quantity};
  }).concat(synced.flatMap(s=>s.positions));
  const valued = positions.filter(p=>p.valueUsd!==null);
  const totalUsd=valued.length || (!positions.length && !incomplete) ? valued.reduce((s,p)=>s+p.valueUsd,0) : null;
  const scope=createHash('sha256').update(JSON.stringify([address,evm])).digest('hex');
  const now=ctx.now?.()??Date.now();
  let change;
  if(ctx.path!=='/discover' && !incomplete && Number.isFinite(totalUsd) && valued.length===positions.length){
    if(ctx.path==='/portfolio'&&ctx.q?.widget!=='true')change=attribution(db,device,scope,now,positions,totalUsd);
    if(positions.length || change){
      db.prepare(`INSERT INTO portfolio_values VALUES(?,?,?,?,?) ON CONFLICT(device,scope,bucket)
        DO UPDATE SET observed=excluded.observed,amount=excluded.amount WHERE amount IS NOT excluded.amount`)
        .run(device,scope,Math.floor(now/900000),now,totalUsd);
      db.prepare('DELETE FROM portfolio_values WHERE device=? AND observed<?').run(device,now-366*86400000);
    }
  }
  const history=db.prepare('SELECT observed AS at,amount AS usd FROM portfolio_values WHERE device=? AND scope=? AND observed>=? ORDER BY observed').all(device,scope,now-90*86400000);
  return {wallet:address, watch, evm, positions, warning:incomplete?'Wallet sync incomplete · partial total':'',
    unpriced:positions.length-valued.length, totalUsd, history,change};
}

// Backcast today's quantities, separately from observed portfolio values.
// Only value complete, date-aligned series. Never carry missing assets as zero.
async function historical(ctx) {
  const days=Number(ctx.q.days || 30);
  if(![7,30,90].includes(days))ctx.fail(400,'Unknown period');
  const p=await portfolio(ctx);
  const day=86400000;
  const midnight=Math.floor((ctx.now?.()??Date.now())/day)*day;
  const end=midnight-1;
  const groups=new Map();
  for(const row of p.positions){
    const {asset,quantity,valueUsd}=row;
    if(!asset.id || !(quantity>0) || !(valueUsd>0))continue;
    const id=(asset.type==='rwa'?'rwas':'coins')+'/'+asset.id;
    const g=groups.get(id) || {id,quantity:0,usd:0,count:0};
    g.quantity+=quantity;g.usd+=valueUsd;g.count++;
    groups.set(id,g);
  }
  const selected=[...groups.values()].sort((a,b)=>b.usd-a.usd).slice(0,10);
  const series=await Promise.all(selected.map(async g=>{
    try{
      const raw=await ctx.cg('/'+g.id+'/market_chart',{days:days+2,...(g.id.startsWith('coins/')?{vs_currency:'usd'}:{})},3600);
      const candles=raw.prices||raw.tokenized_prices||[];
      const points=new Map();
      for(const [at,quote] of candles){
        const bucket=Math.floor(at/day);
        if(at<=end && at>=midnight-(days+1)*day && quote>0 && at>(points.get(bucket)?.at??0))points.set(bucket,{at,quote});
      }
      if(points.size!==days+1)return null;
      return {...g,points};
    }catch{return null;}
  }));
  const included=series.filter(Boolean);
  const values=[];
  if(included.length)for(let i=days;i>=0;i--){
    const at=end-i*day;
    const usd=included.reduce((sum,x)=>sum+x.quantity*x.points.get(Math.floor(at/day)).quote,0);
    if(!Number.isFinite(usd))ctx.fail(422,'Value unavailable');
    values.push({at,usd});
  }
  return {values,days,covered:included.reduce((s,x)=>s+x.count,0),total:p.positions.length,
    coveragePct:p.totalUsd>0?100*included.reduce((s,x)=>s+x.usd,0)/p.totalUsd:null,warning:p.warning};
}

function rulesFor(ctx) {
  // Older installs could create the exact same rule twice. Prefer an active
  // rule already inside its band so an app update cannot trigger a second hit.
  const rows=ctx.db.prepare('SELECT * FROM daily_alert WHERE device=? ORDER BY rowid DESC').all(ctx.device)
  const winners=new Map()
  for(const row of rows){
    const id=JSON.stringify([key(JSON.parse(row.asset)),row.direction,row.target])
    const prior=winners.get(id)
    if(!prior||2*row.active+row.inside>2*prior.active+prior.inside)winners.set(id,row)
  }
  if(winners.size===rows.length)return rows
  const keep=new Set(winners.values())
  const remove=ctx.db.prepare('DELETE FROM daily_alert WHERE device=? AND id=?')
  for(const row of rows)if(!keep.has(row))remove.run(ctx.device,row.id)
  return rows.filter(r=>keep.has(r))
}

function alerts(ctx) {
  const format = r=>({...r,asset:JSON.parse(r.asset)});
  const rules = rulesFor(ctx).map(({id,asset,direction,target,active,last,checked,inside})=>
    format({id,asset,direction,target,active:!!active,last,checked,inside:!!inside}));
  const events = ctx.db.prepare('SELECT id,rule,asset,direction,target,price,at FROM daily_event WHERE device=? ORDER BY at DESC,rowid DESC LIMIT 50')
    .all(ctx.device).map(format);
  return {rules,events};
}

async function evaluate(ctx) {
  const {db, device} = ctx;
  const rules = rulesFor(ctx).filter(r=>r.active);
  const prices = await quotes(ctx,rules.map(r=>JSON.parse(r.asset)));
  const now = Date.now();
  let unavailable = 0;
  db.exec('BEGIN IMMEDIATE');
  try {
    for (const rule of rules) {
      const usd = prices.get(key(JSON.parse(rule.asset)))?.priceUsd;
      if (usd == null) { unavailable++; continue; }
      const hit = rule.direction==='above' ? usd >= rule.target : usd <= rule.target;
      // A second poll or edit during price lookup must not emit a duplicate
      // alert or overwrite a more recent observation.
      const updated = db.prepare('UPDATE daily_alert SET last=?, checked=?, inside=?, revision=revision+1 WHERE device=? AND id=? AND revision=?')
        .run(usd,now,+hit,device,rule.id,rule.revision);
      if (updated.changes && hit && !rule.inside) db.prepare('INSERT INTO daily_event VALUES(?,?,?,?,?,?,?,?)')
        .run(device,randomUUID(),rule.id,rule.asset,rule.direction,rule.target,usd,now);
    }
    db.prepare('DELETE FROM daily_event WHERE device=? AND id NOT IN (SELECT id FROM daily_event WHERE device=? ORDER BY at DESC,rowid DESC LIMIT 50)').run(device,device);
    db.exec('COMMIT');
  } catch(e) { db.exec('ROLLBACK'); throw e; }
  return {...alerts(ctx), unavailable};
}

// CoinGecko reports both fiat quotes against 1 BTC. The endpoint has no
// provider timestamp, so retain when this exact response was first fetched.
const receivedRates=new WeakMap();
async function localValue(ctx,totalUsd) {
  const currency=String(ctx.q?.currency??'USD').toUpperCase();
  if(!['INR','EUR','GBP'].includes(currency)||!Number.isFinite(totalUsd))return;
  try{
    const response=await ctx.cg('/exchange_rates',{},300);
    const usd=response.rates?.usd?.value,local=response.rates?.[currency.toLowerCase()]?.value;
    if(!Number.isFinite(usd)||usd<=0||!Number.isFinite(local)||local<=0)return;
    const amount=totalUsd*(local/usd);
    if(!Number.isFinite(amount))return;
    if(!receivedRates.has(response))receivedRates.set(response,Date.now());
    return {currency,amount,fetchedAt:receivedRates.get(response)};
  }catch{return}
}

export async function handle(ctx) {
  const {method,path,db,body:b,device,fail} = ctx;
  if (method === 'GET' && path === '/markets') return markets(ctx);
  if (!['/portfolio','/portfolio/history','/portfolio/wallet','/portfolio/manual','/watchlist','/alerts','/alerts/evaluate'].includes(path)) return;
  if (!device) fail(401,'Device identity required.');
  if (method==='GET') {
    if (path==='/portfolio') {
      const data=await portfolio(ctx);
      const [conversion]=await Promise.all([
        data.positions.length?localValue(ctx,data.totalUsd):undefined,
        fillImages(ctx.cg,data.positions.map(p=>p.asset))
      ]);
      if(conversion)data.conversion=conversion;
      return data;
    }
    if (path==='/portfolio/history') return historical(ctx);
    if (path==='/alerts') {
      const data=alerts(ctx);
      await fillImages(ctx.cg,[...data.rules,...data.events].map(r=>r.asset));
      return data;
    }
    if (path==='/watchlist') {
      const assets = db.prepare('SELECT asset FROM daily_assets WHERE device=? AND watched=1 ORDER BY rowid DESC').all(device).map(r=>JSON.parse(r.asset));
      const [prices] = await Promise.all([ctx.q.only==='assets' ? new Map() : quotes(ctx,assets),fillImages(ctx.cg,assets)]);
      return {assets,items:assets.map(asset=>({asset,priceUsd:null,...prices.get(key(asset))}))};
    }
    return;
  }
  if (method!=='POST') return;
  if (path==='/watchlist'||path==='/portfolio/manual') {
    const asset = validateAsset(b.asset,fail), k=key(asset);
    const field=path==='/watchlist'?'watched':'quantity';
    if (field==='watched' && typeof b.watched !== 'boolean') fail(400,'Choose whether to watch.');
    if (field==='quantity' && b.quantity!==null && !(typeof b.quantity==='number' && b.quantity>0 && b.quantity<=1e30))
      fail(400,'Enter a positive quantity.');
    const value = field==='watched' ? +b.watched : b.quantity;
    if (db.prepare('SELECT count(*) AS n FROM daily_assets WHERE device=? AND key!=?').get(device,k).n>=100)
      fail(409,'Remove a saved asset before adding more.');
    db.prepare(`INSERT INTO daily_assets(device,key,asset,${field}) VALUES(?,?,?,?)
      ON CONFLICT(device,key) DO UPDATE SET asset=excluded.asset,${field}=excluded.${field}
      WHERE asset IS NOT excluded.asset OR ${field} IS NOT excluded.${field}`)
      .run(device,k,JSON.stringify(asset),value);
    db.prepare('DELETE FROM daily_assets WHERE device=? AND key=? AND watched=0 AND quantity IS NULL').run(device,k);
    return {ok:true};
  }
  if (path==='/portfolio/wallet') {
    if(b.family==='evm'){
      if(b.address==='')db.prepare('DELETE FROM daily_evm WHERE device=?').run(device);
      else {
        if(typeof b.address!=='string'||!/^0x[0-9a-fA-F]{40}$/.test(b.address))fail(400,'Enter an EVM public address.');
        db.prepare('INSERT INTO daily_evm VALUES(?,?) ON CONFLICT(device) DO UPDATE SET address=excluded.address WHERE address<>excluded.address').run(device,b.address.toLowerCase());
      }
      return {ok:true};
    }
    if(b.family!=null&&b.family!=='solana')fail(400,'Unknown chain family.');
    if (b.address==='') db.prepare('DELETE FROM daily_wallet WHERE device=?').run(device);
    else {
      if (typeof b.address!=='string'||!/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(b.address)) fail(400,'Enter a Solana public address.');
      db.prepare('INSERT INTO daily_wallet VALUES(?,?) ON CONFLICT(device) DO UPDATE SET address=excluded.address WHERE address<>excluded.address').run(device,b.address);
    }
    return {ok:true};
  }
  if (path==='/alerts/evaluate') return evaluate(ctx);
  if (path==='/alerts') {
    const rows = rulesFor(ctx);
    if (b.id && !rows.some(r=>r.id===b.id)) fail(404,'Rule no longer exists.');
    if (b.id && b.remove===true) {
      db.prepare('DELETE FROM daily_alert WHERE id=? AND device=?').run(b.id,device);
    } else if (b.id && typeof b.active==='boolean') {
      db.prepare('UPDATE daily_alert SET active=?,revision=revision+1 WHERE id=? AND device=? AND active<>?').run(+b.active,b.id,device,+b.active);
    } else {
      if (!['above','below'].includes(b.direction) || typeof b.target!=='number' || !(b.target>0 && b.target<1e30))
        fail(400,'Choose a threshold and a positive USD price.');
      const asset=b.id?JSON.parse(rows.find(r=>r.id===b.id).asset):validateAsset(b.asset,fail)
      const match=rows.find(r=>key(JSON.parse(r.asset))===key(asset)&&r.direction===b.direction&&r.target===b.target)
      if(match){
        if(b.id&&b.id!==match.id)fail(409,'This price alert already exists.')
        if(!match.active)db.prepare('UPDATE daily_alert SET active=1,revision=revision+1 WHERE id=? AND device=?').run(match.id,device)
        return {...alerts(ctx),existing:true}
      }
      if (b.id) {
        db.prepare('UPDATE daily_alert SET direction=?,target=?,inside=0,active=1,last=NULL,checked=NULL,revision=revision+1 WHERE device=? AND id=?')
          .run(b.direction,b.target,device,b.id);
      } else {
        if (rows.length>=30) fail(409,'Remove a rule before adding more.');
        db.prepare('INSERT INTO daily_alert(device,id,asset,direction,target,active) VALUES(?,?,?,?,?,1)')
          .run(device,randomUUID(),JSON.stringify(asset),b.direction,b.target);
      }
    }
    return alerts(ctx);
  }
}
