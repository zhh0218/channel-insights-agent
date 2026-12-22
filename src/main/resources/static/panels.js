import {esc,icon,num,date,names,period,empty,idLabel,checkFor,writer,labels,comparison,quarter,decompose,score} from './view.js';

export function panel(title,content,actions='',label='') {
  return `<header class="panel-head flex"><div><small>${esc(label)}</small><h2 id="dialogTitle">${esc(title)}</h2></div>
      <button class="icon-button" data-act="close" aria-label="关闭">${icon('close',22)}</button></header>
    <div class="panel-body">${content}</div>
    ${actions?`<div class="panel-actions">${actions}</div>`:''}`;
}

export function audit(log) {
  const ops={login:'登录',logout:'退出',workspace:'工作区',ask:'查询',replay:'回放',snapshot:'打开记录',evidence:'交易证据',prepare:'准备草稿',save:'保存',confirm:'确认提交',cancel:'撤回',verify:'外部对照',audit:'查看审计'};
  return panel('组织操作记录',`<p class="muted">显示本组织最近 100 条操作。记录账号、授权、动作和返回状态，不包含提问内容与回访备注。</p>
    ${log.map(e=>`<div class="audit-item"><small>${date(e.AT_TIME)} · ${names[e.CHANNEL]} · ${esc(e.USER_ROLE)}</small>
    <div class="flex"><b>${esc(e.USERNAME)} · ${esc(ops[e.OPERATION]||e.OPERATION)}</b>
    <span class="${e.HTTP_STATUS>=400?'red':'green'}">${e.HTTP_STATUS}</span></div>
    ${e.RESOURCE_ID?`<small>#${idLabel(e.RESOURCE_ID)}</small>`:''}</div>`).join('')}`);
}

export function identity(actor) {
  const roles={SALES:'渠道销售',MANAGER:'销售经理',ANALYST:'只读分析员'};
  return panel('当前工作区',`<dl><dt>组织</dt><dd>${esc(actor.org)}</dd><dt>账号</dt><dd>${esc(actor.username)}</dd>
    <dt>岗位</dt><dd>${roles[actor.role]}</dd><dt>授权范围</dt><dd>${names[actor.scope]}</dd></dl>
    <p>订单来自同一份公开样例。历史、草稿和确认记录仅对当前账号及其授权范围可见。</p>`,
    `${actor.role==='MANAGER'?'<button class="secondary" data-act="audit">查看审计</button>':''}
      <button class="primary" data-act="logout">退出账号</button>`);
}

export function trace(a,ws,replay=null) {
  const f=a.filters, c=checkFor(ws,a.queryId), i=a.intent;
  const p=a.plan,t=a.trace;
  if(!p || !t) return panel('旧版查询',esc(a.question)+' · 历史查询缺少新口径依据，请重新发起查询。');
  const verify=ws.actor.role==='MANAGER' && ws.dataAgentEnabled && p.metric==='DECLINE' && !p.minBase
    && p.basis==='YOY' && !a.focusKey && a.ranking.length>0;
  const rows=[
    ['查询编号','#'+idLabel(a.queryId)], ['上轮查询',a.previousId?'#'+idLabel(a.previousId):'独立查询'],
    ['订单期间',quarter(p.start)+' 对比 '+quarter(p.priorStart)+' · '+comparison(p)],
    ['工作区权限',names[f.scope]],['实际渠道',names[f.channel]], ['订单币种',f.currency+' · 不折算汇率'],
    ['共同客户','两个季度各有至少一笔订单的经销商'],
    ['优先级',p.label+'取正值降序，相同分数按经销商编号升序。取前 '+f.limit+' 家'],
    ['上期门槛',num(p.minBase,4)+' '+f.currency+' · 仅影响榜单'],
    ['比率分母',p.denominator], ['排名资格',a.eligibleCount+' 家符合，排除零基数 '+a.excludedZeroBase+' 家'],
    ['客户焦点',a.focusKey?'第 '+a.focus.rank+' 名 · #'+a.focusKey+' · '+a.focus.source:'未选中'],
    ['原始榜单','#'+idLabel(a.focus.listId)+' · '+a.focus.originalQuestion],
    ['数据来源','AdventureWorksDW · SalesAmount'],
    ['订单明细',num(a.summary?.lines??0,0)+' 行'],['耗时',a.elapsedMs+' ms'],
    ['意图解析',({offline:'本地规则',fallback:'已回退本地规则',openai:'OpenAI 兼容接口'})[i.provider]]
  ];
  if (i.model) rows.push(['模型',i.model],['返回意图',i.action??'未识别'],['模型耗时',i.elapsedMs+' ms'],
    ['输入 / 输出词元',(i.inputTokens??'未知')+' / '+(i.outputTokens??'未知')]);
  rows.push(['预计模型费用',i.estimatedCny==null?'缺少用量或单价':i.estimatedCny+' 元']);
  const details=`<div class="callout">${esc(a.question)}</div>
    <dl>${rows.map(([k,v])=>`<dt>${k}</dt><dd>${esc(v)}</dd>`).join('')}</dl>
    <h3>执行过程</h3>
    <div class="stages">${t.steps.map(s=>`<div><b>${esc(({intent:'提取',plan:'规划',aggregate:'汇总',evidence:'明细'})[s.stage])}</b> ${esc(s.detail)} · ${s.elapsedMs} ms</div>`).join('')}</div>
    <ul>${t.decisions.map(s=>`<li>${esc(s)}</li>`).join('')}</ul>
    <details class="technical"><summary>查看输入、模型提议与最终计划</summary>
      <pre>${esc(JSON.stringify({input:t.input,proposal:t.proposal,plan:p,focus:a.focus,dataset:t.dataset},null,2))}</pre></details>
    <h3>核对结果</h3>${a.summary?`<p class="green">${icon('check')} 季度汇总与月度合计一致</p>`:'<p>本次需要澄清，未返回交易结果。</p>'}
    <p class="muted">百分比先汇总再计算，上期为零时不计算。仅上期或仅本期有交易，均不足以判断流失或新增。回放使用已保存提议和当前数据，不调用模型。</p>
    ${replay?`<div id="replayed" class="callout">本地回放 · ${replay.elapsedMs} ms<br>
      ${[['planMatched','计划'],['focusMatched','客户'],['resultMatched','结果'],['datasetMatched','数据版本']].map(([k,v])=>v+(replay[k]?'一致':'不一致')).join(' · ')}</div>`:''}
    ${c?`<div class="callout">${esc(c.mode)} · ${esc(c.message)} · ${c.elapsedMs} ms<br>${esc(c.compared?.join(' · '))}</div>`:''}
    ${verify && (!c || c.status==='MATCH')?`<p class="muted">调用已配置的 DataAgent 可能产生费用。结果对照会发送筛选条件，语义对照会发送本轮原文与上轮条件。无法核实时会暂停回访。</p>
     <button class="secondary" data-act="verify" data-id="${a.queryId}" data-key="RESULT">确认发送条件对照</button>
     ${t.input.question?`<button class="secondary" data-act="verify" data-id="${a.queryId}" data-key="SEMANTIC">确认发送原文对照</button>`:''}`:''}`;
  const actions=`<button class="secondary" data-act="open" data-id="${a.queryId}">打开此查询</button>
    <button class="primary" data-act="replay" data-id="${a.queryId}">本地回放</button>`;
  return panel('统计口径与查询依据',details,actions,'只读查询 · '+date(a.createdAt));
}

export function evidence(e,ws) {
  const r=e.customer,f=e.filters,p=e.plan;
  const groups=new Map();
  for(const line of e.lines) {
    if(!groups.has(line.orderId)) groups.set(line.orderId,[]);
    groups.get(line.orderId).push(line);
  }
  const d=ws.drafts.find(d=>d.queryId===e.queryId && d.resellerKey===r.resellerKey && d.status==='DRAFT');
  const c=checkFor(ws,e.queryId);
  const blocked=c && c.status!=='MATCH';
  const records=[p.start,p.priorStart].map(start=>{
    const current=start===p.start;
    return `<div class="flex detail-title"><h3>${quarter(start)}</h3><b>${current?r.currentOrders:r.previousOrders} 笔订单 · ${num(current?r.current:r.previous,4)}</b></div>
      ${Array.from(groups.entries()).filter(([,lines])=>quarter(lines[0].date)===quarter(start)).map(([id,lines])=>
        `<details class="order"><summary><span>${lines[0].date}　${esc(id)}</span><span>${lines.length} 行 ${icon('smallDown',15)}</span></summary>
        <table><thead><tr><th>行号</th><th>产品编号</th><th>数量</th><th>销售额</th></tr></thead><tbody>
          ${lines.map(l=>`<tr><td>${l.line}</td><td>${l.productKey}</td><td>${l.units}</td><td>${num(l.amount,4)}</td></tr>`).join('')}
        </tbody></table></details>`).join('')}`;
  }).join('');
  const detail=`<div class="focus-amounts"><div>${quarter(p.priorStart)}<b>${num(r.previous)}</b></div><div>本期销售额<b>${num(r.current)}</b></div><div>${p.label}<b class="${p.direction==='UP'?'green':'red'}">${score(r.score,p.metric)}</b></div></div>
    <div class="callout"><b>${icon('check',16)} 第 ${r.rank} 名 · 已核对两期订单</b><p>这家经销商两期均有下单。金额变化不能证明客户流失。建议核实补货节奏与产品组合。</p></div>
    ${decompose(e.attribution,"这家客户",true)}${records}
    <footer class="source-note">${esc(e.source)}<br>币种 ${f.currency} · 按订单日期 · 金额保留四位小数<br>
      <button class="link" data-act="trace" data-id="${e.queryId}">查询 #${idLabel(e.queryId)} ${icon('right',13)}</button></footer>
    ${blocked?`<p class="warning">${esc(c.message)}</p>`:''}`;
  const actions=blocked || !writer(ws)?'':d?`<button class="primary" data-act="edit" data-id="${d.id}">继续编辑草稿</button>`:
    `<button class="primary" data-act="draft" data-key="${r.resellerKey}" data-id="${e.queryId}">${icon('note')} 创建回访草稿</button>`;
  return panel(r.name,detail,actions,`#${r.resellerKey} · ${period(f)}`);
}

export function edit(d,ws,review=false) {
  const b=d.binding;
  if(!b) return panel('旧版草稿','请重新查询以绑定订单证据。');
  const intro=`<div class="draft-target"><b>${esc(d.name)}</b><p>#${d.resellerKey} · ${names[d.channel]} · 第 ${b.rank} 名 · ${labels[b.metric]} ${score(b.score,b.metric)}</p>
   <small>原榜 #${idLabel(b.listId)} · ${esc(b.originalQuestion)}<br>本次选择 · ${esc(b.question)}<br>
     ${num(b.previous,4)} → ${num(b.current,4)} ${d.currency} · ${esc(b.orders.join(' / '))}</small>
   <button class="link" data-act="inspect" data-id="${d.queryId}" data-key="${d.resellerKey}">核对交易证据 ${icon('right',12)}</button></div>`;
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
      <div class="row-actions"><button class="link" data-act="inspect" data-key="${d.resellerKey}" data-id="${d.queryId}">交易证据</button>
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
