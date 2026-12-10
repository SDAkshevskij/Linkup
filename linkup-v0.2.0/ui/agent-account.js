import {native} from './activity.js';
import {initWorkflowLibrary, localResultText, workflowStepLabel} from './agent-workflows.js';

const draftLabels={
    wait:'Подождать',launch_app:'Открыть приложение',find_and_click:'Найти и нажать',
    click_node:'Нажать элемент',swipe:'Прокрутить',long_press:'Удерживать элемент',
    back:'Вернуться',home:'Открыть главный экран',extract_text:'Считать текст'
};
const draftFields={
    ms:'Миллисекунды',package:'Приложение',uri:'Адрес',text:'Текст',match:'Совпадение',
    nodeId:'Элемент',direction:'Направление',distance:'Расстояние',variable:'Переменная',
    save:'Записать в',equals:'Сравнить с',count:'Повторов',value:'Значение',args:'Параметры',
    from:'Из переменной',field:'Поле',bind:'Подставить переменные'
};

function renderDraft(section,list,source){
    let steps=[];
    if(source){
        try{
            const parsed=JSON.parse(source).steps;
            if(Array.isArray(parsed))steps=parsed;
        }catch{}
    }
    renderSteps(list,steps);
    section.hidden=!steps.length;
    if(section.hidden)section.open=false;
}

function renderSteps(list,steps){
    list.replaceChildren(...steps.map(step=>{
        const row=document.createElement('li');
        const title=document.createElement('strong');
        title.textContent=step.type==='tool'?workflowStepLabel(step.params?.name):
            Object.prototype.hasOwnProperty.call(draftLabels,step.type)?draftLabels[step.type]:workflowStepLabel(step.type);
        row.append(title);
        for(const [name,value] of Object.entries(step.params||{})){
            if(step.type==='tool'&&name==='name')continue;
            const detail=document.createElement('small');
            detail.textContent=(Object.prototype.hasOwnProperty.call(draftFields,name)?draftFields[name]:name)+' — '+value;
            row.append(detail);
        }
        return row;
    }));
}

export function initAgentAccount(){
    if(!window.LinkUpNative)return;
    const element=id=>document.getElementById(id);
    const dialog=element('agentRoom');
    const trigger=element('agentOpen');
    const account=element('agentProfile'), model=element('agentModel'), status=element('agentStatus');
    const memory=element('agentMemory'), memoryShare=element('agentMemoryShare');
    const activity=element('agentActivity'), activityShare=element('agentActivityShare');
    const calendar=element('agentCalendar'), calendarShare=element('agentCalendarShare');
    const apps=element('agentApps'), appsShare=element('agentAppsShare');
    const launchApproval=element('agentLaunchApproval'), launchAccept=element('agentLaunchAccept'), launchDecline=element('agentLaunchDecline');
    const launchObserve=element('agentLaunchObserve');
    const memoryText=element('agentMemoryText'), memoryEditor=element('agentMemoryEditor');
    const memoryEntries=element('agentMemoryEntries'), memoryState=element('agentMemoryState');
    const workflows=initWorkflowLibrary(element,native,renderSteps,data=>{
        render(data);
        status.scrollIntoView({block:'nearest'});
    });
    let activeProfile='', editing='', memoryRequest=0, calendarPermission=false, launchId='';
    let timer, lastData='', phase='', loadedAccount='', requestActive=false;
    const phases={
        loading:'Открываем аккаунты на этом устройстве',
        waiting_for_browser:'Завершите вход в системном браузере и вернитесь в LinkUp.',
        switching:'Переключаем аккаунт',
        signing_out:'Закрываем сеанс',
        loading_models:'Получаем доступные модели',
        awaiting_sign_in:'Требуется повторный вход в ChatGPT.',
        consent_declined:'Вход отменён. Позже можно вернуться к подключению.',
        access_denied:'ChatGPT ограничил доступ для этого аккаунта.',
        rate_limited:'Лимит ChatGPT исчерпан. Проверьте раздел использования.',
        local_signout_only:'На устройстве вы вышли. Отмену в ChatGPT подтвердить не удалось.',
        network_error:'Не удалось связаться с ChatGPT. Проверьте сеть и повторите.',
        storage_or_identity_error:'Не удалось подтвердить или сохранить аккаунт ChatGPT.',
        browser_unavailable:'Системный браузер недоступен.',
        running:'Выполняем задачу',
        cancelled:'Остановлено',
        completed:'Ответ получен',
        running_workflow:'Выполняем сценарий на устройстве',
        workflow_completed:'Сценарий выполнен'
    };
    const busy=value=>['loading','waiting_for_browser','switching','loading_models','running','running_workflow','signing_out'].includes(value);
    function options(select,values,value,label){
        const previous=select.value;
        const next=values.map(entry=>new Option(label(entry),entry.id));
        select.replaceChildren(...next);
        if(next.some(option=>option.value===value))select.value=value;
        else if(next.some(option=>option.value===previous))select.value=previous;
    }
    function render(data){
        const serial=JSON.stringify(data);
        if(serial===lastData)return;
        lastData=serial;
        phase=data.phase;
        const accounts=data.accounts||[], models=data.models||[];
        element('agentAccount').hidden=!accounts.length;
        options(account,accounts,data.active,(entry)=>entry.email||'Аккаунт ChatGPT');
        options(model,models,'',entry=>entry.label);
        const running=busy(phase);
        const profile=data.active||'';
        if(profile!==activeProfile||['switching','signing_out','waiting_for_browser'].includes(phase)){
            resetMemory();
            resetActivity();
            resetCalendar();
            resetApps();
        }
        activeProfile=profile;
        workflows.sync(profile,running,data.task?.draft);
        memory.hidden=!profile;
        memoryShare.disabled=running||!data.plan;
        activity.hidden=!profile;
        activityShare.disabled=running||!data.plan;
        calendar.hidden=!profile;
        calendarShare.disabled=running||!data.plan;
        calendarPermission=data.calendarPermission===true;
        element('agentCalendarStatus').hidden=calendarPermission;
        if(!calendarPermission)calendarShare.setAttribute('aria-pressed','false');
        apps.hidden=!profile;
        appsShare.disabled=running||!data.plan;
        element('agentScreenSettings').hidden=running||!data.screenSupported||data.screenAccess;
        element('agentMemoryNew').disabled=running;
        memoryEditor.querySelector('button[type=submit]').disabled=running;
        for(const id of ['agentConnect','agentReconnect','agentSignOut','agentFolder','agentClearFolder']){
            element(id).disabled=running;
        }
        account.disabled=running;
        model.disabled=running||!models.length;
        element('agentReloadModels').hidden=!data.plan||running;
        element('agentSignOut').hidden=!accounts.find(value=>value.id===data.active)?.connected;
        element('agentConnect').textContent=accounts.length?'Добавить аккаунт ChatGPT':'Continue with ChatGPT';
        element('agentReconnect').hidden=!data.active;
        element('agentStop').hidden=!['running','running_workflow','waiting_for_browser','loading_models'].includes(phase);
        element('agentRun').disabled=running||!models.length||!data.plan;
        element('agentClearFolder').hidden=!data.folder;
        element('agentNames').disabled=!data.folder||running;
        if(!data.folder)element('agentNames').setAttribute('aria-pressed','false');
        const approval=data.launchApproval;
        launchApproval.hidden=!approval;
        launchObserve.hidden=!data.screenAccess;
        if(launchObserve.hidden)launchObserve.setAttribute('aria-pressed','false');
        if(launchId!==(approval?.id||'')){
            launchId=approval?.id||'';
            launchAccept.disabled=false;
            launchDecline.disabled=false;
            launchObserve.disabled=false;
            launchObserve.setAttribute('aria-pressed','false');
            element('agentLaunchTarget').textContent=approval?.label||'';
            element('agentLaunchPackage').textContent=approval?.package||'';
            if(approval)launchApproval.scrollIntoView({block:'nearest'});
        }
        status.textContent=approval?'Ждём подтверждения':phases[phase]||
            (phase==='idle'?(data.plan?'Используется план ChatGPT':'Подключите план ChatGPT, чтобы выбрать модель.'):phase);
        const steps=element('agentSteps'), trace=data.task?.actions||[];
        steps.replaceChildren(...trace.map(entry=>{
            const step=document.createElement('li');
            const label=document.createElement('span');
            const description=entry.workflowStep?workflowStepLabel(entry.workflowStep):entry.description||'Действие агента';
            label.textContent=entry.requested?'Запрос агента · '+description:description;
            step.append(label);
            if(entry.appActionOutcome){
                const note=document.createElement('small');
                const outcomes={changed:'Интерфейс изменился.',declined:'Подтверждение не получено.',
                    stale:'Элемент уже изменился.',accepted_without_visible_change:'Android принял нажатие. Изменений на экране не видно.',
                    window_approved:'Доступ к новому окну подтверждён.',window_declined:'Доступ к новому окну отклонён.',
                    entered:'Текст введён.',accepted_without_text_confirmation:'Android принял ввод. Проверить текст не удалось.'};
                note.textContent=outcomes[entry.appActionOutcome]||'Действие или его результат недоступны.';
                step.append(note);
            }
            if(entry.result?.names?.length){
                const found=document.createElement('ul');
                for(const name of entry.result.names){
                    const item=document.createElement('li');
                    item.textContent=name;
                    found.append(item);
                }
                step.append(found);
            }
            if(entry.result?.limited){
                const note=document.createElement('small');
                note.textContent='Проверена часть папки.';
                step.append(note);
            }
            return step;
        }));
        steps.hidden=!trace.length;
        const result=element('agentResult');
        result.textContent=data.task?.text||localResultText(data.task?.localResult);
        result.hidden=!result.textContent;
        renderDraft(element('agentDraft'),element('agentDraftSteps'),data.task?.draft);
        if(!data.plan)loadedAccount='';
        if(data.plan&&phase==='idle'&&data.active!==loadedAccount&&!models.length){
            loadedAccount=data.active;
            act('agentModels');
        }
    }
    async function act(action,args){
        try{
            const data=await native(action,args);
            if(dialog.open)render(data);
        }catch(error){status.textContent=error.message;}
    }
    async function poll(){
        if(!dialog.open||requestActive)return;
        requestActive=true;
        try{await act('agentState');}
        finally{requestActive=false;}
    }
    function closeEditor(){
        editing='';
        memoryText.value='';
        memoryEditor.hidden=true;
        element('agentMemoryNew').hidden=false;
    }
    function resetMemory(){
        memoryRequest++;
        memory.open=false;
        memoryEntries.replaceChildren();
        memoryState.textContent='';
        memoryShare.setAttribute('aria-pressed','false');
        closeEditor();
    }
    function resetActivity(){
        activity.open=false;
        activityShare.setAttribute('aria-pressed','false');
    }
    function resetCalendar(){
        calendar.open=false;
        calendarShare.setAttribute('aria-pressed','false');
    }
    function resetApps(){
        apps.open=false;
        appsShare.setAttribute('aria-pressed','false');
    }
    function edit(entry){
        editing=entry?.id||'';
        memoryText.value=entry?.text||'';
        memoryEditor.hidden=false;
        element('agentMemoryNew').hidden=true;
        memoryText.focus();
    }
    function showEntries(entries){
        memoryState.textContent=entries.length?'':'В памяти пока нет записей.';
        memoryEntries.replaceChildren(...entries.map(entry=>{
            const row=document.createElement('li');
            const text=document.createElement('span');
            text.textContent=entry.text;
            const change=document.createElement('button');
            change.type='button';
            change.className='agent-link';
            change.textContent='Изменить';
            change.onclick=()=>edit(entry);
            const remove=document.createElement('button');
            remove.type='button';
            remove.className='agent-link';
            remove.textContent='Удалить';
            remove.onclick=()=>{
                if(remove.dataset.confirm==='yes'){
                    memoryAction('agentMemoryDelete',{id:entry.id});
                }else{
                    remove.dataset.confirm='yes';
                    remove.textContent='Подтвердить удаление';
                }
            };
            const actions=document.createElement('div');
            actions.className='agent-memory-actions';
            actions.append(change,remove);
            row.append(text,actions);
            return row;
        }));
    }
    async function memoryAction(action,args={}){
        if(!activeProfile||busy(phase))return;
        const request=++memoryRequest;
        try{
            const response=await native(action,{account:activeProfile,...args});
            if(request!==memoryRequest||!memory.open)return;
            if(action==='agentMemorySave')closeEditor();
            showEntries(response.entries);
        }catch(error){
            if(request===memoryRequest&&memory.open)memoryState.textContent=error.message;
        }
    }
    trigger.hidden=false;
    trigger.onclick=()=>{
        dialog.showModal();
        poll();
        timer=setInterval(poll,650);
    };
    dialog.addEventListener('close',()=>{clearInterval(timer);resetMemory();resetActivity();resetCalendar();resetApps();workflows.close();});
    memory.addEventListener('toggle',()=>{
        if(memory.open)memoryAction('agentMemory');
        else{
            memoryRequest++;
            memoryEntries.replaceChildren();
            closeEditor();
        }
    });
    element('agentMemoryNew').onclick=()=>edit();
    element('agentMemoryClose').onclick=closeEditor;
    memoryEditor.onsubmit=event=>{
        event.preventDefault();
        memoryAction('agentMemorySave',editing?{id:editing,text:memoryText.value}:{text:memoryText.value});
    };
    memoryShare.onclick=()=>memoryShare.setAttribute('aria-pressed',String(memoryShare.getAttribute('aria-pressed')!=='true'));
    activityShare.onclick=()=>activityShare.setAttribute('aria-pressed',String(activityShare.getAttribute('aria-pressed')!=='true'));
    calendarShare.onclick=()=>{
        if(!calendarPermission){act('agentCalendarPermission');return;}
        calendarShare.setAttribute('aria-pressed',String(calendarShare.getAttribute('aria-pressed')!=='true'));
    };
    appsShare.onclick=()=>appsShare.setAttribute('aria-pressed',String(appsShare.getAttribute('aria-pressed')!=='true'));
    element('agentConnect').onclick=()=>act('agentConnect');
    element('agentReconnect').onclick=()=>{loadedAccount='';act('agentConnect',{account:account.value});};
    element('agentSignOut').onclick=()=>{loadedAccount='';act('agentSignOut');};
    element('agentReloadModels').onclick=()=>act('agentModels');
    element('agentUsage').onclick=()=>{
        if(phase==='awaiting_sign_in')loadedAccount='';
        act('agentUsage');
    };
    account.onchange=()=>{loadedAccount='';element('agentNames').setAttribute('aria-pressed','false');act('agentSwitch',{account:account.value});};
    element('agentFolder').onclick=()=>act('agentChooseFolder');
    element('agentClearFolder').onclick=()=>act('agentClearFolder');
    element('agentStop').onclick=()=>act('agentStop');
    element('agentScreenSettings').onclick=()=>act('agentScreenSettings');
    launchObserve.onclick=()=>launchObserve.setAttribute('aria-pressed',String(launchObserve.getAttribute('aria-pressed')!=='true'));
    function answerLaunch(approve){
        if(!launchId)return;
        const observe=approve&&!launchObserve.hidden&&launchObserve.getAttribute('aria-pressed')==='true';
        launchAccept.disabled=true;
        launchDecline.disabled=true;
        launchObserve.disabled=true;
        act('agentAnswerLaunch',{id:launchId,approve,observe});
    }
    launchAccept.onclick=()=>answerLaunch(true);
    launchDecline.onclick=()=>answerLaunch(false);
    element('agentNames').onclick=event=>{
        const button=event.currentTarget;
        button.setAttribute('aria-pressed',String(button.getAttribute('aria-pressed')!=='true'));
    };
    element('agentTask').onsubmit=event=>{
        event.preventDefault();
        const permission=element('agentNames');
        const allowNames=permission.getAttribute('aria-pressed')==='true';
        const memoryAccount=memoryShare.getAttribute('aria-pressed')==='true'?activeProfile:'';
        const activityAccount=activityShare.getAttribute('aria-pressed')==='true'?activeProfile:'';
        const calendarAccount=calendarPermission&&calendarShare.getAttribute('aria-pressed')==='true'?activeProfile:'';
        const appsAccount=appsShare.getAttribute('aria-pressed')==='true'?activeProfile:'';
        permission.setAttribute('aria-pressed','false');
        memoryShare.setAttribute('aria-pressed','false');
        activityShare.setAttribute('aria-pressed','false');
        calendarShare.setAttribute('aria-pressed','false');
        appsShare.setAttribute('aria-pressed','false');
        act('agentRun',{task:element('agentPrompt').value,model:model.value,allowNames,memoryAccount,activityAccount,calendarAccount,appsAccount});
    };
}
