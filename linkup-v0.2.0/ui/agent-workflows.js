const labels=new Map(Object.entries({
    device_time:'Прочитать время устройства',battery_status:'Проверить заряд батареи',wait:'Подождать',
    activity_day_summary:'Собрать сводку активности',
    set:'Записать значение',pick:'Взять поле результата',if:'Проверить условие',repeat:'Повторить шаги',end:'Завершить блок',
    assert:'Проверить результат',output:'Показать результат'
}));

export const workflowStepLabel=step=>labels.get(step)||step||'Шаг сценария';

export function localResultText(result){
    if(result==null)return '';
    if(typeof result!=='object')return String(result);
    if(typeof result.local_time==='string')return result.local_time.replace('T','  ')+'  ·  '+result.zone;
    if(typeof result.percent==='number')return result.percent+'%  ·  '+(result.charging?'заряжается':'от батареи');
    if(typeof result.recorded_app_ms==='number')return 'Минуты активности · '+
        new Intl.NumberFormat('ru',{maximumFractionDigits:1}).format(result.recorded_app_ms/60000)+'\nСеансы · '+result.sessions;
    return '';
}

const clockSource=JSON.stringify([
    {type:'tool',params:{name:'device_time',save:'clock'}},
    {type:'output',params:{variable:'clock'}}
],null,2);

export function initWorkflowLibrary(element,native,renderSteps,onRun){
    const panel=element('agentWorkflowLibrary'), list=element('agentWorkflowEntries');
    const review=element('agentWorkflowReview'), status=element('agentWorkflowStatus');
    const form=element('agentWorkflowEditor'), title=element('agentWorkflowName'), source=element('agentWorkflowSource');
    const primary=element('agentWorkflowPrimary'), remove=element('agentWorkflowDelete');
    const interval=element('agentWorkflowInterval'), lastRun=element('agentWorkflowLastRun');
    let account='', busy=true, selected, editing, draft, pending=false, generation=0, confirmDelete=false;

    function select(entry){
        selected=entry;
        confirmDelete=false;
        remove.textContent='Удалить';
        review.hidden=!entry;
        form.hidden=true;
        if(!entry)return;
        element('agentWorkflowTitle').textContent=entry.name;
        renderSteps(element('agentWorkflowSteps'),JSON.parse(entry.source));
        primary.textContent=entry.approved?'Запустить локально':'Одобрить эту версию';
        element('agentWorkflowTiming').hidden=!entry.approved;
        interval.value=String(entry.interval||0);
        const run=entry.lastRun;
        lastRun.textContent=run?new Date(run.at).toLocaleString('ru')+' · '+
            (run.success?localResultText(run.result)||'Выполнено':'Сценарий остановился'):
            entry.interval?'Android запускает сценарий по возможности.':'';
    }

    function showEditor(entry,input){
        editing=entry;
        review.hidden=true;
        form.hidden=false;
        status.textContent='';
        title.value=entry?.name||'';
        source.value=input;
        title.focus();
    }

    async function fetch(action,args={}){
        if(busy||pending)return null;
        pending=true;
        const request=generation;
        try{
            const response=await native(action,{account,...args});
            return generation===request&&panel.open?response:null;
        }catch(error){
            if(generation===request&&panel.open)status.textContent=error.message;
            return null;
        }finally{pending=false;}
    }

    async function refresh(id=selected?.id){
        const response=await fetch('agentWorkflows');
        if(!response)return;
        const entries=response.entries||[];
        list.replaceChildren(...entries.map(entry=>{
            const row=document.createElement('li'), button=document.createElement('button');
            button.type='button';
            button.textContent=entry.name;
            button.onclick=()=>select(entry);
            row.append(button);
            return row;
        }));
        status.textContent=entries.length?'':'Создайте сценарий или сохраните подготовленные агентом шаги.';
        if(form.hidden||id)select(entries.find(entry=>entry.id===id));
    }

    function reset(){
        generation++;
        editing=null;
        select(null);
        status.textContent='';
        title.value='';
        source.value='';
        list.replaceChildren();
    }

    panel.addEventListener('toggle',()=>{if(panel.open)refresh();else reset();});
    element('agentWorkflowNew').onclick=()=>showEditor(null,clockSource);
    element('agentWorkflowEdit').onclick=()=>showEditor(selected,JSON.stringify(JSON.parse(selected.source),null,2));
    element('agentWorkflowCancel').onclick=()=>select(selected);
    element('agentSaveDraft').onclick=()=>{
        if(!draft)return;
        panel.open=true;
        select(null);
        const proposed=JSON.parse(draft).steps;
        showEditor(null,JSON.stringify(proposed,null,2));
    };
    form.onsubmit=async event=>{
        event.preventDefault();
        const saved=await fetch('agentWorkflowSave',{
            id:editing?.id||'',version:editing?.version||'',name:title.value,source:source.value
        });
        if(saved)await refresh(saved.id);
    };
    primary.onclick=async()=>{
        if(!selected)return;
        const {id,version,digest,approved}=selected;
        if(approved){
            const state=await fetch('agentWorkflowRun',{id,version});
            if(state)onRun(state);
        }else{
            const approvedEntry=await fetch('agentWorkflowApprove',{id,version,digest});
            if(approvedEntry)select(approvedEntry);
        }
    };
    interval.onchange=async()=>{
        if(!selected)return;
        const {id,version}=selected;
        const response=await fetch('agentWorkflowSchedule',{id,version,minutes:Number(interval.value)});
        if(response)select(response);
        else if(selected?.id===id)interval.value=String(selected.interval||0);
    };
    remove.onclick=async()=>{
        if(!selected)return;
        if(!confirmDelete){confirmDelete=true;remove.textContent='Подтвердить удаление';return;}
        const {id,version}=selected;
        if(await fetch('agentWorkflowDelete',{id,version}))await refresh();
    };

    return {
        sync(profile,running,currentDraft){
            if(account!==profile){reset();panel.open=false;account=profile;}
            const finished=busy&&!running;
            busy=running;
            draft=currentDraft;
            for(const button of [primary,remove,element('agentWorkflowEdit'),element('agentWorkflowNew'),
                form.querySelector('button[type=submit]'),element('agentSaveDraft'),interval])button.disabled=busy;
            if(finished&&panel.open)refresh();
        },
        close(){panel.open=false;reset();}
    };
}
