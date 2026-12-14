import {createHmac, randomBytes, sign} from 'node:crypto'

const endpoints = ['Kraken', 'Binance', 'Coinbase', 'OKX']
export function exchangesFor(wallet, env=process.env) {
  return endpoints.filter(venue=>{
    const prefix=venue.toUpperCase()
    return wallet && wallet===env[prefix+'_OWNER_WALLET'] && env[prefix+'_API_KEY'] &&
      env[prefix+'_API_SECRET'] && (venue!=='OKX'||env.OKX_PASSPHRASE)
  })
}

const symbols=new Map(Object.entries({
  BTC:'bitcoin',ETH:'ethereum',SOL:'solana',USD:'usd',USDT:'tether',USDC:'usd-coin',
  XRP:'ripple',ADA:'cardano',DOT:'polkadot',DOGE:'dogecoin',LINK:'chainlink',BNB:'binancecoin',
  SUI:'sui',LTC:'litecoin',AVAX:'avalanche-2',ATOM:'cosmos',TRX:'tron',POL:'polygon-ecosystem-token',
  SHIB:'shiba-inu',UNI:'uniswap',XLM:'stellar',BCH:'bitcoin-cash',NEAR:'near',OP:'optimism',
  AAVE:'aave',WIF:'dogwifcoin',JUP:'jupiter-exchange-solana',DAI:'dai',PEPE:'pepe',BONK:'bonk'
}))
const encode=object=>Buffer.from(JSON.stringify(object)).toString('base64url')
function jwt(apiKey,secret,path) {
  const now=Math.floor(Date.now()/1000)
  const header=encode({alg:'ES256',kid:apiKey,typ:'JWT',nonce:randomBytes(16).toString('hex')})
  const body=encode({sub:apiKey,iss:'cdp',nbf:now,exp:now+120,uri:'GET api.coinbase.com'+path})
  const unsigned=header+'.'+body
  const signature=sign('sha256',Buffer.from(unsigned),{key:secret.replace(/\\n/g,'\n'),dsaEncoding:'ieee-p1363'})
  if(signature.length!==64)throw Error('Unsupported credential')
  return unsigned+'.'+signature.toString('base64url')
}

async function get(url,headers) {
  const res=await fetch(url,{method:'GET',headers,redirect:'error',signal:AbortSignal.timeout(9500)})
  if(!res.ok)throw Error('Venue unavailable')
  return res.json()
}

// All paths are constants. No client-provided hosts, request paths or credentials.
export async function readBalances(venue, wallet, env=process.env) {
  if(!exchangesFor(wallet,env).includes(venue))throw Error('Unauthorized')
  const key=env[venue.toUpperCase()+'_API_KEY'],secret=env[venue.toUpperCase()+'_API_SECRET']
  const balances=new Map()
  function add(code,...amounts) {
    if(typeof code!=='string'||!code||amounts.some(n=>n==null||String(n).trim()===''||!Number.isFinite(Number(n))))throw Error('Malformed amount')
    balances.set(code,amounts.reduce((s,n)=>s+Number(n),balances.get(code)||0))
  }
  if(venue==='Binance'){
    const query='omitZeroBalances=true&timestamp='+Date.now()
    const signature=createHmac('sha256',secret).update(query).digest('hex')
    const r=await get('https://api.binance.com/api/v3/account?'+query+'&signature='+signature,{'X-MBX-APIKEY':key})
    for(const b of r.balances)add(b.asset,b.free,b.locked)
  }else if(venue==='OKX'){
    const path='/api/v5/account/balance', time=new Date().toISOString()
    const signature=createHmac('sha256',secret).update(time+'GET'+path).digest('base64')
    const r=await get('https://www.okx.com'+path,{'OK-ACCESS-KEY':key,'OK-ACCESS-SIGN':signature,
      'OK-ACCESS-TIMESTAMP':time,'OK-ACCESS-PASSPHRASE':env.OKX_PASSPHRASE})
    if(r.code!=='0')throw Error('Balance unavailable')
    for(const b of r.data[0].details)add(b.ccy,b.cashBal)
  }else if(venue==='Coinbase'){
    const path='/api/v3/brokerage/accounts'
    let cursor=''
    for(let n=0;n<12;n++){
      const r=await get('https://api.coinbase.com'+path+'?limit=250'+(cursor?'&cursor='+encodeURIComponent(cursor):''),
        {Authorization:'Bearer '+jwt(key,secret,path)})
      for(const b of r.accounts) if(!b.deleted_at) add(b.currency,b.available_balance.value,b.hold?.value??0)
      if(!r.has_next)break
      if(!r.cursor||r.cursor===cursor||n===11)throw Error('Incomplete account list')
      cursor=r.cursor
    }
  }else throw Error('Unsupported venue')
  return Array.from(balances,([code,quantity])=>({code,quantity,id:symbols.get(code)||null})).filter(r=>r.quantity!==0)
}
