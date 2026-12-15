const menu=document.getElementById('menu')
const nav=document.getElementById('nav')
function showMenu(open){
 menu.setAttribute('aria-expanded',String(open))
 nav.classList.toggle('open',open)
}
menu.onclick=()=>showMenu(!nav.classList.contains('open'))
document.addEventListener('click',e=>{if(!menu.contains(e.target))showMenu(false)})
document.addEventListener('keydown',e=>{
 if(e.key==='Escape'&&nav.classList.contains('open')){showMenu(false);menu.focus()}
})
const code=document.getElementById('code')
document.querySelector('.qr').onclick=()=>code.showModal()
code.addEventListener('click',e=>{
 if(e.target===code&&!code.matches(':hover'))code.close()
})
const screens=[
 ['compare-pepe','Several matching tokens in the Android search results'],
 ['launch-asset','A live price chart and source-dated market summary'],
 ['launch-call','A paper call with a time horizon, benchmark and private notes'],
 ['swap','USDC to SOL quote settings with slippage and routing options']
]
const steps=Array.from(document.querySelectorAll('.steps details'))
const screen=document.getElementById('screen')
function view(i){
 steps.forEach((el,index)=>el.open=index===i)
 screen.alt=screens[i][1]
 screen.src='/media/'+screens[i][0]+'.png'
}
steps.forEach((el,i)=>el.querySelector('summary').onclick=e=>{e.preventDefault();view(i)})
document.querySelectorAll('.choice').forEach((el,i)=>el.onclick=()=>view(i))
