"use strict";
const $=id=>document.getElementById(id);
const channels={"ALL":"全渠道","Specialty Bike Shop":"专业自行车店","Value Added Reseller":"增值经销商","Warehouse":"仓储渠道"};
let channel="ALL", selected, draft, revision=0;
const tasks=new Map();
const money=x=>(Math.round(Math.abs(x)/100)/100).toLocaleString("en-US",{minimumFractionDigits:2,maximumFractionDigits:2});
const sign=x=>x<0?"−":x>0?"+":"";
const sum=(array,fn)=>array.reduce((n,x)=>n+fn(x),0);
const dealers=sample.map(r=>{
 const [a,b]=r.periods.map(period=>sum(Object.values(period),row=>row[0]));
 return {...r,a,b,decline:a-b,both:r.periods.every(p=>Object.keys(p).length>0)};
});
function growth(a,b){
 if(!a)return "<strong>无基数</strong>";
 return '<strong class="'+(b<a?"down":"up")+'">'+sign(b-a)+Math.abs((b-a)*100/a).toFixed(2)+'%</strong>';
}
function metric(title,number,caption){
 return '<div class="stat"><small>'+title+'</small>'+number+'<small>'+caption+'</small></div>';
}
function draw(){
 const rows=dealers.filter(r=>channel==="ALL"||r.channel===channel);
 const common=rows.filter(r=>r.both);
 const declined=common.filter(r=>r.decline>0).sort((a,b)=>b.decline-a.decline||a.id-b.id);
 const a=sum(rows,r=>r.a),b=sum(rows,r=>r.b),c=sum(common,r=>r.a),d=sum(common,r=>r.b);
 $("stats").innerHTML=metric("总体同比",growth(a,b),"本期 "+money(b))+metric("共同客户同比",growth(c,d),"两期交易 "+common.length+" 家")+metric("降额客户","<strong>"+declined.length+" 家</strong>","限共同客户");
 const parts=[["仅本期交易",b-d],["仅上期交易",c-a],["共同客户变动",d-c]];
 const max=Math.max(...parts.map(p=>Math.abs(p[1])));
 $("bridge").innerHTML=parts.map(([key,x])=>'<div class="barline"><span>'+key+'</span><div class="track"><i class="'+(x<0?'negative':'')+'" style="'+(x<0?'right':'left')+':50%;width:'+Math.abs(x)*50/max+'%"></i></div><b>'+sign(x)+money(x)+'</b></div>').join("");
 $("statement").textContent="净增加 "+money(b-a)+" 美元。仅本期交易的经销商贡献超过另两组的减少额。两期样本无法证明首次购买或流失。";
 const top=declined.slice(0,Number($("limit").value));
 const table=$("ranking");table.replaceChildren();
 top.forEach((r,i)=>{
  const tr=document.createElement("tr");tr.dataset.id=r.id;
  tr.innerHTML='<td><span class="rank">'+String(i+1).padStart(2,"0")+'</span><button aria-label="查看经销商 '+r.id+' 的证据">#'+r.id+'</button></td><td>'+money(r.a)+'</td><td>'+money(r.b)+'</td><td class="down"><b>'+money(r.decline)+'</b></td>';
  tr.onclick=()=>{show(r);if(matchMedia("(max-width:980px)").matches)$("detail").parentElement.scrollIntoView({block:"start"});};
  table.append(tr);
 });
 $("scope").textContent="从 "+channels[channel]+" 的 "+declined.length+" 家降额经销商中重排，展示 "+top.length+" 家。选择编号查看订单。";
 for(const b of $("channels").children)b.setAttribute("aria-pressed",b.dataset.channel===channel);
 show(top[0]);
}
function show(r){
 const abandoned=Boolean(draft);
 selected=r;draft=null;
 for(const tr of $("ranking").children)tr.setAttribute("aria-selected",Number(tr.dataset.id)===r.id);
 $("selected").textContent="#"+r.id;
 $("detail").innerHTML='<small>'+channels[r.channel]+' · 同比减少</small><div class="amount"><b>$'+money(r.decline)+'</b><span class="down">−'+(r.decline*100/r.a).toFixed(2)+'%</span></div>'+
 r.periods.map((p,i)=>Object.entries(p).map(([key,[amount,n]])=>'<div class="order"><div>'+(2012+i)+' Q3<small>'+key+'</small></div><b>'+money(amount)+'<small>'+n+' 行明细</small></b></div>').join("")).join("")+
 '<div class="fact"><b>两季均有下单</b><p>金额下降无法证明客户流失。回访时可核实采购节奏和库存情况。</p></div>';
 $("draft").hidden=true;$("new").hidden=false;
 $("new").textContent=tasks.has(r.id)?"再次确认，验证去重":"起草回访任务";
 $("notice").textContent=abandoned?"已撤回先前草稿，未新增任务。":"";
}
function showTasks(){
 $("count").textContent=tasks.size;
 $("tasks").replaceChildren();
 if(!tasks.size)$("tasks").innerHTML="<small>暂无任务。确认草稿后会在这里登记。</small>";
 for(const task of tasks.values()){
  const div=document.createElement("div"),info=document.createElement("small"),b=document.createElement("b");
  div.className="task";b.textContent=task.code+" · 经销商 #"+task.id;
  info.textContent=task.owner+" · "+task.date+" 到期";
  div.append(b,info,task.note);$("tasks").prepend(div);
 }
}
function today(offset){
 const d=new Date();d.setDate(d.getDate()+offset);
 return [d.getFullYear(),String(d.getMonth()+1).padStart(2,"0"),String(d.getDate()).padStart(2,"0")].join("-");
}
function version(){
 if(draft){draft.v=++revision;$("draftTitle").textContent="回访草稿 V"+revision;}
}
$("new").onclick=()=>{
 if(tasks.has(selected.id)){
  $("notice").textContent="已返回原任务 "+tasks.get(selected.id).code+"，未增加任务。";return;
 }
 $("notice").textContent="";draft={id:selected.id};version();
 $("new").hidden=true;$("draft").hidden=false;
 $("owner").value="销售一组";$("date").min=today(0);$("date").value=today(3);
 $("note").value="两期均有交易，销售额减少 "+money(selected.decline)+" 美元。请核实补货计划有无调整、哪些品类库存充足。";
};
$("draft").oninput=version;
$("draft").onsubmit=e=>{
 e.preventDefault();
 const owner=$("owner").value.trim(),note=$("note").value.trim();
 if(!draft||draft.id!==selected.id||tasks.has(selected.id))return;
 if(!owner||!note){$("notice").textContent="请输入有效负责人和提纲。";return;}
 const code="CRM-"+String(tasks.size+1).padStart(3,"0");
 tasks.set(draft.id,{...draft,owner,date:$("date").value,note,code});
 draft=null;show(selected);showTasks();$("notice").textContent="已登记 "+code+"，仅在本页有效。";
};
$("cancel").onclick=()=>show(selected);
$("limit").onchange=draw;
for(const [key,label] of Object.entries(channels)){
 const b=document.createElement("button");b.textContent=label;b.dataset.channel=key;
 b.onclick=()=>{if(channel!==key){channel=key;draw();}};$("channels").append(b);
}
$("clear").onclick=()=>{tasks.clear();draft=null;channel="ALL";$("limit").value="5";draw();showTasks();};
$("play").onclick=()=>{$("film").showModal();document.querySelector("video").play().catch(()=>{});};
$("close").onclick=()=>$("film").close();
$("film").onclose=()=>document.querySelector("video").pause();
draw();showTasks();
