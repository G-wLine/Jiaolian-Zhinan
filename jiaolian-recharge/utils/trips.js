const stations=require('../data/stations');
const labels=['初始','进站','出站','进站','出站','消费','消费','补票','补票','充值','充值'];
const stamp=t=>/^(19|20)\d{12}$/.test(t)?t.replace(/(....)(..)(..)(..)(..)(..)/,'$1-$2-$3  $4:$5:$6'):'时间未核实';
const fare=t=>t==='FFFFFFFF'?'未核实':'¥'+(parseInt(t,16)/100).toFixed(2);
async function read(query){
    const rows=[],checks=[],history=[];
    async function record(p,i,n,id){
        const s=String(await query('00B2'+i.toString(16).padStart(2,'0').toUpperCase()+p+'00','交通记录 '+id+'/'+i)||'').toUpperCase();
        const sw=s.slice(-4);
        if(sw!=='9000'){
            if(i===1)checks.push(id+' · '+(sw==='6A82'?'文件未找到':sw==='6A83'?'无记录':'未读到('+(sw||'ERR')+')'));
            return '';
        }
        const body=s.slice(0,-4);
        if(body.length!==n*2){checks.push(id+'/'+i+' · 长度异常 '+body.length/2+' B');return '';}
        return /^(0+|F+)$/.test(body)?'':body;
    }
    const rail=await record('D4',1,128,'1A');
    if(rail){
        const state=rail.slice(28,30);
        if(!rail.startsWith('27017D'))checks.push('1A · 记录头异常');
        else if(['01','02'].includes(state)){
            const stop=i=>{
                const city=rail.slice(30+4*i,34+4*i),line=rail.slice(170+2*i,172+2*i),num=rail.slice(70+16*i,86+16*i);
                return (/^0{12}/.test(num)&&stations[city+'00'+line+num.slice(-4)])||[city,line,num].join(' / ');
            };
            const start=rail.slice(134,148),end=rail.slice(148,162);
            rows.push('●  '+stop(0)+'\n     '+stamp(start)+(state==='02'?'\n│\n○  '+stop(1)+'\n     '+stamp(end):'\n│  已进站，尚无出站记录'));
            if(state==='02'&&end<start)checks.push('1A · 出站早于进站');
        }else if(state!=='00')checks.push('1A · 未知状态 '+state);
    }
    for(let i=1;i<=10;i++){
        const s=await record('F4',i,48,'1E');
        if(!s||s.startsWith('00'))break;
        const key=[s.slice(64,68),s.slice(20,24),s.slice(24,28)];
        const place=(s.slice(18,20)==='01'&&stations[key.join('')])||key.join(' / ');
        rows.push('●  '+(labels[parseInt(s.slice(0,2),16)]||s.slice(0,2))+'   '+stamp(s.slice(50,64))+'\n     '+place+'\n     金额 '+fare(s.slice(34,42))+'     余额 '+fare(s.slice(42,50)));
    }
    for(let i=1;i<=10;i++){
        const s=await record('C4',i,23,'18');
        if(!s)break;
        history.push(stamp(s.slice(32,46))+'   '+fare(s.slice(10,18))+'   类型 '+s.slice(18,20));
    }
    if(history.length)rows.push('钱包明细 · 18\n'+history.join('\n'));
    if(!rows.length)rows.push('暂无可显示的交易记录');
    return rows.concat(checks);
}
module.exports={read};
