function indexFor(rows, target) {
    if (!target) return -1;
    const key = String(target).replace(/^v/,'');
    return rows.findIndex(row => (typeof row === 'string' ? row.split(/\s+/)[0] : row.version).replace(/^v/,'') === key);
}
function focus(page, rows, target, dataLog) {
    const index=indexFor(rows,target);
    if (index<0) return;
    const change={focused:index};
    if(dataLog) change['dataVersions['+index+'].open']=true;
    page.setData(change,()=>wx.nextTick(()=>{
        wx.pageScrollTo({selector:'#log-'+index,duration:180});
        page._highlight=setTimeout(()=>page.setData({focused:-1}),2200);
    }));
}
module.exports={indexFor,focus};
