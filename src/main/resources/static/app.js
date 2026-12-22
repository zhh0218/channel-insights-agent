import {icon,esc,dashboard,assistant,names} from './view.js';
import {panel,trace,evidence,edit,follow,history} from './panels.js';

const $=selector=>document.querySelector(selector);
const root=$('#app'), dialog=$('#panel');
let ws, current, turns=[], common=false, tab='drafts', busy=false, timer;
const cache=new Map();
const page=()=>['follow','history'].includes(location.hash.slice(1))?location.hash.slice(1):'overview';

async function api(path,body,method=body?'POST':'GET') {
  const result=await fetch('/api'+path,{method,headers:body?{'Content-Type':'application/json'}:{},
    body:body?JSON.stringify(body):undefined});
  const data=await result.json().catch(()=>({}));
  if(!result.ok) throw Error(data.message||'服务返回异常，请刷新后重试。');
  return data;
}

function notify(text) {
  clearTimeout(timer);
  const toast=$('#toast');
  toast.textContent=text;
  toast.classList.add('show');
  timer=setTimeout(()=>toast.classList.remove('show'),3500);
}

async function run(action) {
  if(busy) return;
  busy=true;
  document.body.setAttribute('aria-busy','true');
  try { await action(); }
  catch(error) {
    const text=error instanceof TypeError?'未能连接工作台，请检查本地服务。':error.message;
    if(dialog.open) {
      dialog.querySelector('.alert')?.remove();
      dialog.querySelector('.panel-body')?.insertAdjacentHTML('afterbegin',`<p class="alert" role="alert">${esc(text)}</p>`);
      dialog.querySelector('.panel-body')?.scrollTo(0,0);
    } else {
      notify(text);
      if(!current) root.innerHTML=`<div class="loading">${esc(text)} <button class="link" data-act="retry">重新加载</button></div>`;
      else syncFilters();
    }
  } finally { busy=false; document.body.removeAttribute('aria-busy'); }
}

function syncFilters() {
  if(!$('#channel')) return;
  const f=current.filters;
  $('#period').value=f.year+' Q'+f.quarter;
  for(const name of ['channel','currency','limit']) if($('#'+name)) $('#'+name).value=f[name];
}

async function workspace() {
  ws=await api('/workspace');
  $('#mode').innerHTML=`<i></i>${ws.intentMode==='offline'?'离线演示':'模型接入'}`;
  $('#role').textContent=ws.scope==='ALL'?'销售经理':names[ws.scope];
  $('#count').textContent=ws.drafts.filter(d=>d.status==='DRAFT').length||'';
}

async function snapshot(id) {
  if(!cache.has(id)) cache.set(id,await api('/queries/'+id));
  return cache.get(id);
}

async function restore(id) {
  const chain=[];
  let next=id;
  while(next && chain.length<8) {
    const a=await snapshot(next);
    chain.unshift(a);
    next=a.previousId;
  }
  const latest=chain.findLast(t=>t.summary);
  if(latest) current=latest;
  if(!current) current=await api('/query',{});
  turns=chain.length?chain:[current];
  common=false;
}

function render() {
  if(!current) return;
  document.querySelectorAll('nav a').forEach(a=>{
    if(a.dataset.page===page()) a.setAttribute('aria-current','page');
    else a.removeAttribute('aria-current');
  });
  if(page()==='follow') root.innerHTML=follow(ws,tab);
  else if(page()==='history') root.innerHTML=history(ws);
  else {
    root.innerHTML=`<div class="layout">${dashboard(current,ws,common)}${assistant(current,ws,turns)}</div>`;
    const thread=$('.thread');
    thread.scrollTop=thread.scrollHeight;
  }
}

function show(html) {
  dialog.innerHTML=html;
  if(!dialog.open) dialog.showModal();
  dialog.scrollTo(0,0);
  $('.panel-body').scrollTo(0,0);
  dialog.querySelector('button')?.focus({preventScroll:true});
}

const draft=id=>ws.drafts.find(d=>d.id===id);
async function prepare(id,key) {
  const existing=ws.drafts.find(d=>d.queryId===id && d.resellerKey===key && d.status==='DRAFT');
  const d=existing??await api('/drafts',{queryId:id,resellerKey:key});
  await workspace();
  render();
  show(edit(d,ws));
}

async function ask(payload,reset=false) {
  const question=payload.question||'';
  const last=turns.at(-1)??current;
  const previousId=reset?undefined:last?.queryId;
  const a=await api('/query',{previousId,...payload});
  cache.set(a.queryId,a);
  if(reset) {turns=[]; common=false;}
  turns=[...turns,a].slice(-12);
  if(a.summary) current=a;
  await workspace();
  render();
  if(a.status==='EXPLAIN') show(evidence(await api('/queries/'+a.queryId+'/evidence/'+a.focusKey),ws));
  else if(a.status==='DRAFT') await prepare(a.queryId,a.focusKey);
  else if(a.status==='CLARIFY') $('#assistant').scrollIntoView({block:'nearest'});
  else if(question || reset) window.scrollTo({top:0,behavior:'smooth'});
}

async function start() {
  await workspace();
  if(ws.history.length) await restore(ws.history[0].queryId);
  else await ask({},true);
  render();
}

async function navigate(target) {
  if(dialog.open) dialog.close();
  if(page()!==target) location.hash=target;
  else render();
}

async function action(button) {
  const {act,id,key}=button.dataset;
  const qid=id||current?.queryId;
  switch(act) {
    case 'retry': return start();
    case 'close': return dialog.close();
    case 'jump': $('#assistant').scrollIntoView({behavior:'smooth'}); $('#message').focus({preventScroll:true}); break;
    case 'reset': return ask({},true);
    case 'ask': return ask({question:key});
    case 'open': await restore(id); await navigate('overview'); window.scrollTo(0,0); break;
    case 'trace': return show(trace(await snapshot(qid),ws));
    case 'tab': tab=key; render(); break;
    case 'chart': {
      common=key==='common';
      const message=$('#message').value;
      const scroll=$('.thread').scrollTop;
      render();
      $('#message').value=message;
      $('.thread').scrollTop=scroll;
      break;
    }
    case 'evidence': return show(evidence(await api('/queries/'+qid+'/evidence/'+key),ws));
    case 'draft': return prepare(qid,Number(key));
    case 'edit': return show(edit(draft(id),ws));
    case 'verify': {
      const result=await api('/queries/'+id+'/verify',{confirmed:true});
      await workspace();
      show(trace(await snapshot(id),ws));
      notify(result.message);
      break;
    }
    case 'cancel':
      return show(panel('撤回这份草稿？','<p>撤回后不再允许提交，已保存的版本仍可在回访中心查看。</p>',
        `<button class="secondary" data-act="edit" data-id="${id}">返回编辑</button>
         <button class="primary" data-act="withdraw" data-id="${id}" data-key="${key}">确认撤回</button>`));
    case 'withdraw':
      await api('/drafts/'+id+'/cancel',{version:Number(key)});
      await workspace();
      dialog.close(); render(); notify('已撤回草稿，未写入模拟 CRM。'); break;
    case 'confirm':
      await api('/drafts/'+id+'/confirm',{version:Number(key),confirmed:true});
      await workspace();
      tab='tasks';
      await navigate('follow');
      notify('已提交 1 条模拟 CRM 待办。'); break;
  }
}

document.addEventListener('click',event=>{
  const button=event.target.closest('[data-act]');
  if(button) run(()=>action(button));
  if(event.target===dialog && event.clientX<dialog.getBoundingClientRect().left) dialog.close();
});
document.addEventListener('submit',event=>{
  event.preventDefault();
  const form=event.target;
  if(form.id==='question') {
    const text=$('#message').value.trim();
    if(text) run(()=>ask({question:text}));
  } else if(form.id==='edit') run(async()=>{
    const review=event.submitter?.value==='review';
    const payload=Object.fromEntries(new FormData(form));
    payload.dueDate=payload.dueDate||null;
    payload.version=Number(form.dataset.version);
    if(review && (!payload.owner.trim() || !payload.dueDate || !payload.note.trim())) {
      throw Error('请填写负责人、到期日和回访问题，再核对提交。');
    }
    const d=await api('/drafts/'+form.dataset.id,payload,'PUT');
    await workspace(); render();
    if(review) show(edit(d,ws,true));
    else {dialog.close(); notify('已保存到回访中心的草稿。');}
  });
});
document.addEventListener('keydown',event=>{
  if(event.target.id==='message' && event.key==='Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault(); $('#question').requestSubmit();
  }
});
root.addEventListener('change',event=>{
  const {id,value}=event.target;
  if(id==='period') {
    const [year,quarter]=value.split(' Q').map(Number);
    run(()=>ask({year,quarter}));
  } else if(['limit','channel','currency'].includes(id)) run(()=>ask({[id]:id==='limit'?Number(value):value}));
});
window.addEventListener('hashchange',()=>{
  if(dialog.open) dialog.close();
  render();
  window.scrollTo(0,0);
});
run(start);
