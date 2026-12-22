const drawings = {
  spark:'M10 3q1 7 8 8-7 1-8 8-1-7-8-8 7-1 8-8M19 2v5m-2.5-2.5h5M19 16v5m-2.5-2.5h5',
  chart:'M4 4v16h16M8 15v-4m5 4V6m5 9V9',
  up:'M4 16l6-6 4 4 6-7m-6 0h6v6',
  down:'M4 8l6 6 4-4 6 7m-6 0h6v-6',
  user:'M16 20v-2a5 5 0 0 0-5-5H8a5 5 0 0 0-5 5v2M9.5 10a3.5 3.5 0 1 0 0-7 3.5 3.5 0 1 0 0 7m6-7a3.5 3.5 0 0 1 0 7m2 3q4 1 4 6',
  filter:'M3 7h9m4 0h5M3 17h4m4 0h10M16 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M11 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  info:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 11v5m0-9v.5',
  list:'M8 4H4v16h16V4h-4M8 3h8v4H8zM8 12h8m-8 4h6',
  db:'M4 6a8 3 0 1 0 16 0A8 3 0 1 0 4 6M4 6v12a8 3 0 0 0 16 0V6M4 12a8 3 0 0 0 16 0',
  clock:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 7v5l3 2',
  calendar:'M4 5h16v15H4zM4 10h16M8 3v4m8-4v4',
  add:'M4 12h16M12 4v16',
  right:'m9 5 7 7-7 7',
  arrow:'M4 12h16m-6-6 6 6-6 6',
  send:'M12 20V4m-7 7 7-7 7 7',
  close:'M6 6l12 12M6 18 18 6',
  check:'M4 13l5 5L20 6',
  note:'M13 4H4v16h16v-9M10 14l1-4 8-8 3 3-8 8z',
  chat:'M5 4h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-9l-5 3v-3a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2M7 9h10M7 13h5',
  search:'M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0m-2 5 6 6',
  smallDown:'m6 9 6 6 6-6'
};
export const icon=(key,size=17)=>`<svg aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="${drawings[key]}"/></svg>`;
export const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
export const names={ALL:'全渠道',VAR:'增值经销商',BIKE:'专业自行车店',WAREHOUSE:'仓储经销商'};
export const num=(n,d=2)=>n==null?'—':n.toLocaleString('en-US',{minimumFractionDigits:d,maximumFractionDigits:d});
export const signed=(n,d=2)=>n==null?'—':(n>0?'+':n<0?'−':'')+num(Math.abs(n),d);
export const date=t=>new Date(t).toLocaleString('zh-CN',{month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false});
export const period=f=>`${f.year} Q${f.quarter} · ${names[f.channel]} · ${f.currency}`;
export const idLabel=id=>id.slice(0,8).toUpperCase();
export const options=(items,selected)=>items.map(([value,label])=>`<option value="${value}" ${value==selected?'selected':''}>${esc(label)}</option>`).join('');
export const empty=text=>`<div class="empty">${icon('list',26)}<p>${esc(text)}</p></div>`;
const badge=n=>n==null?'<span class="muted">无基数</span>':`<span class="trend ${n>=0?'positive':'negative'}">${icon(n>=0?'up':'down',15)}${num(Math.abs(n))}%</span>`;
const metric=(label,v,trend,foot,symbol)=>`<article class="metric card">
  <div class="flex"><span>${label}</span><i class="metric-icon">${icon(symbol,18)}</i></div>
  <div class="metric-total">${v}</div><div class="metric-foot">${trend}${foot}</div>
</article>`;

export const labels={DECLINE:'销售降额',GROWTH:'销售增额',DECLINE_RATE:'销售降幅',GROWTH_RATE:'销售增幅',ORDER_DECLINE:'订单减少笔数',ORDER_GROWTH:'订单增加笔数'};
export const comparison=p=>p?.basis==='QOQ'?'环比':'同比';
export const quarter=d=>d.slice(0,4)+' Q'+Math.ceil(Number(d.slice(5,7))/3);
export const score=(value,code)=>num(value,code.includes('RATE')?4:code.includes('ORDER')?0:2)+(code.includes('RATE')?'%':code.includes('ORDER')?' 笔':'');
export const writer=ws=>ws.actor.role!=='ANALYST';

export function decompose(v, title='共同客户',compact=false) {
  if(!v) return '';
  const data=[['订单笔数','orders','ordersPct',0],['销售件数','units','unitsPct',0],
              ['每单金额','perOrder','perOrderPct',2],['每件平均金额','perUnit','perUnitPct',2]];
  return `<section class="decomp ${compact?'inset':'card'}"><div class="flex"><h2>${esc(title)} · 量价拆解</h2>
    <button class="link" data-act="formula" aria-expanded="false">计算方法 ${icon('smallDown',13)}</button></div>
    <div class="parts">${data.map(([label,k,change,n])=>`<div><small>${label}</small><strong>${num(v.previous[k],n)} → ${num(v.current[k],n)}</strong>
        <span class="${v[change]<0?'red':'green'}">${v[change]==null?'无基数':signed(v[change])+'%'}</span></div>`).join('')}</div>
    <div class="formula" hidden>先用上期每件平均金额乘以件数变化，得到数量影响 <b>${signed(v.quantityEffect,4)}</b>。
       销售额差额再扣除数量影响，剩余的件均金额影响为 <b>${signed(v.unitValueEffect,4)}</b>。
       两者合计 <b>${signed(v.amountChange,4)}</b>。件均金额受产品组合、折扣等因素影响，单靠这些数据无法认定降价或流失。</div>
  </section>`;
}

function metrics(s,prior) {
  const ratio=s.commonCount?s.declining*100/s.commonCount:null;
  return `<div class="metrics">
    ${metric('经销商销售额',num(s.current),badge(s.yoy),`${prior} ${num(s.previous)}`,'chart')}
    ${metric('共同客户销售额',num(s.commonCurrent),badge(s.commonYoy),`${prior} ${num(s.commonPrevious)}`,'user')}
    ${metric('销售额下降客户',`${s.declining}<small> / ${s.commonCount} 家</small>`,
      `<span class="bar"><i style="width:${ratio??0}%"></i></span>`,`占共同客户 ${ratio==null?'—':num(ratio,1)+'%'}`,'down')}
  </div>`;
}

function selector(label,id,items,value,symbol='') {
  return `<label class="select">${symbol?icon(symbol,15):''}<select aria-label="${label}" id="${id}">${options(items,value)}</select>${icon('smallDown',14)}</label>`;
}

export function dashboard(a,ws,common) {
  const f=a.filters,s=a.summary;
  const p=a.plan;
  const quarters=['2013 Q3','2013 Q2','2013 Q1','2012 Q4','2012 Q3','2012 Q2','2012 Q1'];
  const currencies=['USD','CAD','GBP','EUR','AUD'];
  const channels=(ws.scope==='ALL'?['ALL']:[]).concat(ws.channels);
  return `<section class="report">
    <div class="page-head flex"><div class="headline"><h1>渠道经营概览</h1>
      <button class="icon-button" aria-label="查看统计口径" title="统计口径" data-act="trace">${icon('info',18)}</button></div>
      <button class="floating" data-act="jump">${icon('spark')} 追问</button>
      <div class="controls">
        ${selector('比较基期','basis',[['YOY','同比'],['QOQ','环比']],p.basis)}
        ${selector('季度','period',quarters.map(x=>[x,x]),f.year+' Q'+f.quarter,'calendar')}
        ${selector('渠道','channel',channels.map(c=>[c,names[c]]),f.channel)}
        ${selector('币种','currency',currencies.map(c=>[c,c]),f.currency)}
      </div>
    </div>
    ${s?metrics(s,quarter(p.priorStart))+`<div class="charts">
      <article class="card chart-card">
        <div class="flex"><h2>月度销售额</h2><div class="segment">
         <button data-act="chart" data-key="all" aria-pressed="${!common}">全部</button>
         <button data-act="chart" data-key="common" aria-pressed="${common}">共同客户</button>
        </div></div>
        ${chart(a,common)}
      </article>
      ${bridge(s,f)}
    </div>${decompose(a.attribution,s.commonCount+' 家共同客户')}${table(a)}`:`<div class="card">${empty('等待确认统计口径')}</div>`}
    <div class="footline">${icon('db',14)} AdventureWorksDW <span>·</span> ${num(s?.lines??0,0)} 行明细
      <button class="link" data-act="trace">查询 #${idLabel(a.queryId)} · ${a.elapsedMs} ms ${icon('right',12)}</button></div>
  </section>`;
}

function chart(a,common) {
  const f=a.filters;
  const data=a.monthly.map(m=>[m.month,common?m.commonPrevious:m.previous,common?m.commonCurrent:m.current]);
  const max=Math.max(1,...data.flatMap(m=>m.slice(1)));
  const unit=max>=10000?10000:1;
  const base=10**Math.floor(Math.log10(max/4));
  const step=Math.ceil(max/4/base)*base;
  const cap=step*4;
  return `<div class="legend"><i></i>${quarter(a.plan.priorStart)}<i></i>${quarter(a.plan.start)}<span>${unit===1?'':'万 '}${f.currency}</span></div>
    <div class="plot">
      ${[4,3,2,1,0].map(n=>`<div class="gridline" style="bottom:${n*25}%"><span>${Number((n*step/unit).toFixed(2))}</span></div>`).join('')}
      ${data.map(([month,old,now])=>`<div class="pair" tabindex="0" aria-label="${month} 月，上期 ${num(old)}，本期 ${num(now)}">
        <i style="height:${100*old/cap}%"></i><i style="height:${100*now/cap}%"></i>
        <span>${month} 月</span><div class="tip"><b>${month} 月 · ${f.currency}</b><br>${quarter(a.plan.priorStart)} · ${Number(a.plan.priorStart.slice(5,7))+month-3*f.quarter+2} 月　${num(old)}<br>${f.year} 年 ${month} 月　${num(now)}</div>
      </div>`).join('')}
    </div>`;
}

function bridge(s,f) {
  const rows=[['仅本期交易',s.currentOnly],['仅上期交易',-s.priorOnly],['共同客户变动',s.commonChange]];
  const max=Math.max(...rows.map(r=>Math.abs(r[1])),1);
  return `<article class="card chart-card bridge">
     <div class="flex"><h2>销售额变动拆解</h2><button class="link" data-act="trace">统计口径 ${icon('right',13)}</button></div>
     <div class="delta-rows">${rows.map(([text,value])=>`<div class="delta">
      <span>${text}</span><span class="track"><i style="width:${Math.abs(value)*50/max}%" class="${value>=0?'gain':'loss'}"></i></span>
      <b class="${value>=0?'green':'red'}">${signed(value)}</b>
     </div>`).join('')}</div>
     <div class="net flex"><span>净变化 <small>${f.currency}</small></span><strong class="${s.change>=0?'green':'red'}">${signed(s.change)}</strong></div>
   </article>`;
}

function table(a) {
  const f=a.filters, list=a.ranking,p=a.plan;
  const orders=p.measure==='ORDERS';
  const limits=[...new Set([2,3,5,10,20,50,100,f.limit])].sort((x,y)=>x-y);
  return `<article class="card ranks">
   <div class="flex ranks-head"><div class="headline"><h2>经销商排名</h2><span class="muted">${a.eligibleCount} 家符合</span></div>
    <div class="controls">
      ${selector('排名指标','metric',Object.entries(labels),p.metric,'filter')}
      ${selector('排名条数','limit',limits.map(n=>[n,'前 '+n+' 名']),f.limit)}
      <form id="threshold"><label>上期销售额 ≥ <input id="minBase" type="number" required min="0" max="1000000000000" step="0.0001" value="${p.minBase}"></label>
        <button class="link" type="submit">应用</button></form>
    </div>
   </div>
   ${list.length?`<div class="table-scroll"><table><thead><tr><th>排名</th><th>经销商</th><th>上期${orders?'笔数':'销售额'}</th><th>本期${orders?'笔数':'销售额'}</th><th>${p.label} ↓</th><th>金额${comparison(p)}</th><th>操作</th></tr></thead>
   <tbody>${list.map(r=>`<tr class="${r.resellerKey===a.focusKey?'selected':''}" data-act="evidence" data-key="${r.resellerKey}">
    <td><span class="pos">${r.rank}</span></td>
    <td><button class="customer" data-act="evidence" data-key="${r.resellerKey}">${esc(r.name)}</button><small>#${r.resellerKey} · ${names[r.channel]}</small></td>
    <td>${orders?r.previousOrders:num(r.previous)}</td><td>${orders?r.currentOrders:num(r.current)}</td>
    <td><b>${score(r.score,p.metric)}</b><div class="dropBar"><i style="width:${r.score/list[0].score*100}%"></i></div></td>
    <td class="${r.yoy<0?'red':'green'}">${signed(r.yoy)}${r.yoy==null?'':'%'}</td>
    <td><button class="link" data-act="evidence" data-key="${r.resellerKey}">下钻 ${icon('right',12)}</button></td>
    </tr>`).join('')}</tbody></table></div>`:empty('共同客户中没有符合当前门槛和「'+p.label+'」的经销商。可切换排序指标或放宽门槛。')}
   </article>`;
}

export const checkFor=(ws,id)=>ws.checks.find(c=>c.queryId===id);

export function assistant(a,ws,turns) {
  const last=turns.at(-1)??a;
  const lead=a.ranking[0];
  const tips=last.status==='CLARIFY'?['按两期均有交易，排前五']: [
     ws.scope==='ALL'?(a.filters.channel==='ALL'?'只看专业自行车店':'切回全渠道'):null,
     lead?(last.focusKey?'这家客户的交易证据':a.plan.direction==='UP'?'看看第一名的订单':'第一名为什么不买了？'):null,
     writer(ws) && lead?(last.focusKey?'就给这家安排回访':'给第一名安排回访'):null,
     '拆解共同客户的件数和件均金额',
     !lead?'按减少金额排前五':null].filter(Boolean);
  return `<aside class="assistant card" id="assistant">
   <div class="assist-head flex"><h2><span class="spark">${icon('spark',20)}</span>分析助手</h2>
    <button class="subtle" data-act="reset" title="新对话">${icon('add',15)} 新对话</button></div>
   <div class="scope"><span>${period(a.filters)} · ${comparison(a.plan)}</span><button class="link" data-act="trace">口径</button></div>
   <div class="thread" aria-live="polite">${turns.map(t=>turn(t)).join('')}</div>
   <div class="compose">
    <div class="suggestions">${tips.map(t=>`<button data-act="ask" data-key="${t}">${t}${icon('arrow',14)}</button>`).join('')}</div>
    <form id="question"><textarea id="message" maxlength="500" rows="2" aria-label="输入经营问题" placeholder="继续追问，或调整筛选条件…" required></textarea>
      <div class="flex"><small>Enter 发送 · Shift + Enter 换行</small><button id="send" aria-label="发送问题">${icon('send',18)}</button></div>
    </form>
    <div class="privacy">${ws.intentMode==='offline'?'本地规则解析 · 不调用外部模型':'模型提取意图 · 数值由本地 SQL 计算'}</div>
   </div>
  </aside>`;
}

function turn(t) {
  const row=t.ranking[0];
  const content=`<p>${esc(t.answer)}</p>`+(t.status==='QUERY' && row && t.plan && !t.answer.includes('合计净变化')?
    `<button class="lead" data-act="evidence" data-id="${t.queryId}" data-key="${row.resellerKey}">
       <b>${esc(row.name)} ${icon('right',14)}</b><span>#${row.resellerKey} · ${t.plan.label} ${score(row.score,t.plan.metric)} ${t.plan.measure==='SALES'?t.filters.currency:''}</span></button>`:'');
  return `<div class="utterance">${esc(t.question)}</div><div class="answer">
    <div class="answer-head">${icon('spark',17)} 分析助手 <span>${t.elapsedMs} ms</span></div>
    ${content}${t.intent.warning?`<p class="warning">${esc(t.intent.warning)}</p>`:''}
    ${`<button class="link source" data-act="trace" data-id="${t.queryId}">${icon('db',13)} 查询依据 · ${idLabel(t.queryId)} ${icon('right',12)}</button>`}
   </div>`;
}
