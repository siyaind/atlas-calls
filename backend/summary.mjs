const number=(n,digits=1)=>n.toLocaleString('en-US',{maximumFractionDigits:digits})
const dollars=n=>n.toLocaleString('en-US',{notation:'compact',style:'currency',currency:'USD',maximumSignificantDigits:3})
export function marketSummary(d){
 const lines=[]
 const {price,change,high,low,cap,fdv,volume,liquidity}=d
 if(!(Number.isFinite(price)&&price>0))return 'No current price available.'
 if(Number.isFinite(change)){
  const direction=Math.abs(change)<0.005?'Flat':(change<0?'Down ':'Up ')+number(Math.abs(change),2)+'%'
  let range=''
  if(high>low&&low>0&&price>=low&&price<=high){
   const share=(price-low)/(high-low)
   range=', '+(share>=.75?'in the top quarter of':share<=.25?'in the bottom quarter of':'near the middle of')+' the day’s range'
  }
  lines.push(direction+' over 24 hours'+range+'.')
 }
 if(d.asset.type==='rwa')lines.push('This price tracks tokenized markets. The underlying can trade at a different price.')
 else if(liquidity>0&&Number.isFinite(volume)&&volume>=0)lines.push(dollars(volume)+' traded over 24 hours across markets with '+dollars(liquidity)+' in reported reserves.')
 else if(cap>0&&Number.isFinite(volume)&&volume>=0)lines.push('24h volume was '+number(100*volume/cap,2)+'% of market cap.')
 if(cap>0&&fdv>cap*1.2)lines.push('Fully diluted value is '+number(fdv/cap,2)+'× the current market cap.')
 return lines.join(' ')
}
