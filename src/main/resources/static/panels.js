import {esc,icon,num,date,names,period,empty,idLabel,checkFor} from './view.js';

export function panel(title,content,actions='',label='') {
  return `<header class="panel-head flex"><div><small>${esc(label)}</small><h2 id="dialogTitle">${esc(title)}</h2></div>
      <button class="icon-button" data-act="close" aria-label="关闭">${icon('close',22)}</button></header>
    <div class="panel-body">${content}</div>
    ${actions?`<div class="panel-actions">${actions}</div>`:''}`;
}

export function trace(a,ws) {
  const f=a.filters, c=checkFor(ws,a.queryId), i=a.intent;
  const rows=[
    ['查询编号','#'+idLabel(a.queryId)], ['上轮查询',a.previousId?'#'+idLabel(a.previousId):'独立查询'],
    ['订单期间',f.year+' Q'+f.quarter+' 对比 '+(f.year-1)+' Q'+f.quarter],
    ['工作区权限',names[f.scope]],['实际渠道',names[f.channel]], ['订单币种',f.currency+' · 不折算汇率'],
    ['共同客户','两个季度各有至少一笔订单的经销商'],
    ['优先级','先限定渠道，再按上期减本期的正差额降序。同额按经销商编号升序。'],
    ['数据来源','AdventureWorksDW · SalesAmount'],
    ['订单明细',num(a.summary?.lines??0,0)+' 行'],['耗时',a.elapsedMs+' ms'],
    ['意图解析',({offline:'本地规则',fallback:'已回退本地规则',openai:'OpenAI 兼容接口'})[i.provider]]
  ];
  if (i.model) rows.push(['模型',i.model],['返回意图',i.action??'未识别'],['模型耗时',i.elapsedMs+' ms'],
    ['输入 / 输出词元',(i.inputTokens??'未知')+' / '+(i.outputTokens??'未知')]);
  rows.push(['预计模型费用',i.estimatedCny==null?'缺少用量或单价':i.estimatedCny+' 元']);
  const details=`<div class="callout">${esc(a.question)}</div>
    <dl>${rows.map(([k,v])=>`<dt>${k}</dt><dd>${esc(v)}</dd>`).join('')}</dl>
    <h3>核对结果</h3><p class="green">${icon('check')} 季度汇总与月度合计一致</p>
    <p class="muted">同比先汇总再计算，展示四舍五入到分。上期为零时不显示同比。仅上期或仅本期有交易，不足以判断流失或新增。</p>
    ${c?`<div class="callout">${esc(c.message)} · ${c.elapsedMs} ms</div>`:''}
    ${ws.dataAgentEnabled?'<p class="muted">独立复核会向所配置的 DataAgent 发送筛选条件，可能产生费用。结果不一致或无法核实时将暂停该查询的回访。</p>':''}`;
  const actions=`<button class="secondary" data-act="open" data-id="${a.queryId}">打开此查询</button>
    ${ws.dataAgentEnabled && !c?`<button class="primary" data-act="verify" data-id="${a.queryId}">确认调用 DataAgent</button>`:''}`;
  return panel('统计口径与查询依据',details,actions,'只读查询 · '+date(a.createdAt));
}

export function evidence(e,ws) {
  const r=e.customer,f=e.filters;
  const groups=new Map();
  for(const line of e.lines) {
    if(!groups.has(line.orderId)) groups.set(line.orderId,[]);
    groups.get(line.orderId).push(line);
  }
  const d=ws.drafts.find(d=>d.queryId===e.queryId && d.resellerKey===r.resellerKey && d.status==='DRAFT');
  const c=checkFor(ws,e.queryId);
  const blocked=c && c.status!=='MATCH';
  const records=[f.year,f.year-1].map(year=>{
    const current=year===f.year;
    return `<div class="flex detail-title"><h3>${year} 年 Q${f.quarter}</h3><b>${current?r.currentOrders:r.previousOrders} 笔订单 · ${num(current?r.current:r.previous,4)}</b></div>
      ${Array.from(groups.entries()).filter(([,lines])=>lines[0].date.startsWith(String(year))).map(([id,lines])=>
        `<details class="order"><summary><span>${lines[0].date}　${esc(id)}</span><span>${lines.length} 行 ${icon('smallDown',15)}</span></summary>
        <table><thead><tr><th>行号</th><th>产品编号</th><th>数量</th><th>销售额</th></tr></thead><tbody>
          ${lines.map(l=>`<tr><td>${l.line}</td><td>${l.productKey}</td><td>${l.units}</td><td>${num(l.amount,4)}</td></tr>`).join('')}
        </tbody></table></details>`).join('')}`;
  }).join('');
  const detail=`<div class="focus-amounts"><div>上年同期<b>${num(r.previous)}</b></div><div>本期销售额<b>${num(r.current)}</b></div><div>减少金额<b class="red">${num(r.decline)}</b></div></div>
    <div class="callout"><b>${icon('check',16)} 已核对两期订单</b><p>这家经销商两期均有下单。销售额下降不能证明客户流失，建议回访了解补货节奏与库存情况。</p></div>
    ${records}
    <footer class="source-note">${esc(e.source)}<br>币种 ${f.currency} · 按订单日期 · 金额保留四位小数<br>
      <button class="link" data-act="trace" data-id="${e.queryId}">查询 #${idLabel(e.queryId)} ${icon('right',13)}</button></footer>
    ${blocked?`<p class="warning">${esc(c.message)}</p>`:''}`;
  const actions=blocked?'':d?`<button class="primary" data-act="edit" data-id="${d.id}">继续编辑草稿</button>`:
    `<button class="primary" data-act="draft" data-key="${r.resellerKey}" data-id="${e.queryId}">${icon('note')} 创建回访草稿</button>`;
  return panel(r.name,detail,actions,`#${r.resellerKey} · ${period(f)}`);
}

export function edit(d,ws,review=false) {
  const intro=`<div class="draft-target"><b>${esc(d.name)}</b><p>#${d.resellerKey} · ${names[d.channel]} · 减少 ${num(d.decline)} ${d.currency}</p>
   <button class="link" data-act="evidence" data-id="${d.queryId}" data-key="${d.resellerKey}">核对交易证据 ${icon('right',12)}</button></div>`;
  const fields=`<form id="edit" data-id="${d.id}" data-version="${d.version}">
    <label>负责人<input name="owner" value="${esc(d.owner)}" placeholder="填写销售负责人" maxlength="40"></label>
    <label>到期日<input type="date" name="dueDate" min="${ws.today}" value="${d.dueDate??''}"></label>
    <label>回访问题<textarea name="note" rows="5" maxlength="800">${esc(d.note)}</textarea></label>
    <p class="muted">保存仅更新草稿。核对并确认后，才会在本机模拟 CRM 中生成一条待办。</p>
    </form>`;
  const confirm=`<dl><dt>负责人</dt><dd>${esc(d.owner)}</dd><dt>到期日</dt><dd>${esc(d.dueDate)}</dd>
    <dt>回访问题</dt><dd>${esc(d.note)}</dd></dl>
    <div class="callout">提交的是以上第 ${d.version} 版内容。确认后生成本地模拟待办，不会联系经销商。</div>`;
  const buttons=review?
    `<button class="secondary" data-act="edit" data-id="${d.id}">返回编辑</button>
     <button class="primary" data-act="confirm" data-id="${d.id}" data-key="${d.version}">确认写入模拟 CRM</button>`:
    `<button class="danger" data-act="cancel" data-id="${d.id}" data-key="${d.version}">撤回草稿</button>
     <button class="secondary" type="submit" form="edit" value="save">保存草稿</button>
     <button class="primary" type="submit" form="edit" value="review">保存并核对</button>`;
  return panel(review?'核对回访待办':'编辑回访草稿',intro+(review?confirm:fields),buttons,`模拟 CRM · 第 ${d.version} 版`);
}

export function follow(ws,tab) {
  const drafts=ws.drafts.filter(d=>d.status==='DRAFT');
  const items=tab==='tasks'?ws.tasks:tab==='cancelled'?ws.drafts.filter(d=>d.status==='CANCELLED'):drafts;
  const tabs=[['drafts','草稿',drafts.length],['tasks','已提交',ws.tasks.length],['cancelled','已撤回',ws.drafts.length-ws.tasks.length-drafts.length]];
  return `<section class="inner"><div class="page-head flex"><h1>回访中心</h1><a class="primary" href="#overview">${icon('add')} 从榜单创建</a></div>
    <div class="card"><div class="subnav flex"><div class="segment">${tabs.map(([key,label,n])=>`<button data-act="tab" data-key="${key}" aria-pressed="${tab===key}">${label} ${n}</button>`).join('')}</div><span class="muted">仅写入本地模拟 CRM</span></div>
    ${items.length?items.map(d=>`<article class="task-row">
      <div><h3>${esc(d.name)} <small>#${d.resellerKey}</small></h3>
      <p>${esc(d.note)||'未填写回访问题'}</p><small>第 ${d.version} 版 · ${d.draftId?'待办':'草稿'} #${idLabel(d.id)}</small></div>
      <div><small>负责人</small><b>${esc(d.owner)||'待定'}</b></div><div><small>到期日</small><b>${d.dueDate??'待定'}</b></div>
      <div class="row-actions"><button class="link" data-act="evidence" data-key="${d.resellerKey}" data-id="${d.queryId}">交易证据</button>
      ${d.status==='DRAFT'?`<button class="secondary" data-act="edit" data-id="${d.id}">编辑</button>`:''}</div></article>`).join(''):
      empty(tab==='drafts'?'暂无草稿。在经营分析中点击客户，核对交易后即可创建回访草稿。':'此处暂无记录。')}
    </div></section>`;
}

export function history(ws) {
  const labels={EXPLAIN:'客户追问',DRAFT:'回访意图',CLARIFY:'待澄清',QUERY:'经营查询',EMPTY:'无数据'};
  return `<section class="inner"><div class="page-head flex"><h1>查询记录</h1><span class="muted">最近 40 次 · 仅当前授权范围</span></div>
    <div class="card">${ws.history.length?ws.history.map(h=>`<button class="history-row" data-act="open" data-id="${h.queryId}">
      <span class="type">${labels[h.status]}</span><span><b>${esc(h.question)}</b><small>${period(h.filters)} · #${idLabel(h.queryId)}</small></span>
      <time>${date(h.createdAt)}</time>${icon('right')}</button>`).join(''):empty('查询后会在此显示记录。')}</div></section>`;
}
