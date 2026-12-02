import {native} from './activity.js';

const draftLabels={
    wait:'Подождать',launch_app:'Открыть приложение',find_and_click:'Найти и нажать',
    click_node:'Нажать элемент',swipe:'Прокрутить',long_press:'Удерживать элемент',
    back:'Вернуться',home:'Открыть главный экран',extract_text:'Считать текст'
};
const draftFields={
    ms:'Миллисекунды',package:'Приложение',uri:'Адрес',text:'Текст',match:'Совпадение',
    nodeId:'Элемент',direction:'Направление',distance:'Расстояние',variable:'Переменная'
};

function renderDraft(section,list,source){
    let steps=[];
    if(source){
        try{
            const parsed=JSON.parse(source).steps;
            if(Array.isArray(parsed))steps=parsed;
        }catch{}
    }
    list.replaceChildren(...steps.map(step=>{
        const row=document.createElement('li');
        const title=document.createElement('strong');
        title.textContent=Object.prototype.hasOwnProperty.call(draftLabels,step.type)?draftLabels[step.type]:step.type;
        row.append(title);
        for(const [name,value] of Object.entries(step.params||{})){
            const detail=document.createElement('small');
            detail.textContent=(Object.prototype.hasOwnProperty.call(draftFields,name)?draftFields[name]:name)+' — '+value;
            row.append(detail);
        }
        return row;
    }));
    section.hidden=!steps.length;
    if(section.hidden)section.open=false;
}

export function initAgentAccount(){
    if(!window.LinkUpNative)return;
    const element=id=>document.getElementById(id);
    const dialog=element('agentRoom');
    const trigger=element('agentOpen');
    const account=element('agentProfile'), model=element('agentModel'), status=element('agentStatus');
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
        completed:'Ответ получен'
    };
    const busy=value=>['loading','waiting_for_browser','switching','loading_models','running','signing_out'].includes(value);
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
        for(const id of ['agentConnect','agentReconnect','agentSignOut','agentFolder','agentClearFolder']){
            element(id).disabled=running;
        }
        account.disabled=running;
        model.disabled=running||!models.length;
        element('agentReloadModels').hidden=!data.plan||running;
        element('agentSignOut').hidden=!accounts.find(value=>value.id===data.active)?.connected;
        element('agentConnect').textContent=accounts.length?'Добавить аккаунт ChatGPT':'Continue with ChatGPT';
        element('agentReconnect').hidden=!data.active;
        element('agentStop').hidden=!['running','waiting_for_browser','loading_models'].includes(phase);
        element('agentRun').disabled=running||!models.length||!data.plan;
        element('agentClearFolder').hidden=!data.folder;
        element('agentNames').disabled=!data.folder||running;
        if(!data.folder)element('agentNames').setAttribute('aria-pressed','false');
        status.textContent=phases[phase]||(phase==='idle'?(data.plan?'Используется план ChatGPT':'Подключите план ChatGPT, чтобы выбрать модель.'):phase);
        const steps=element('agentSteps'), trace=data.task?.actions||[];
        steps.replaceChildren(...trace.map(entry=>{
            const step=document.createElement('li');
            const label=document.createElement('span');
            const description=entry.description||'Действие агента';
            label.textContent=entry.requested?'Запрос агента · '+description:description;
            step.append(label);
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
        result.textContent=data.task?.text||'';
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
    trigger.hidden=false;
    trigger.onclick=()=>{
        dialog.showModal();
        poll();
        timer=setInterval(poll,650);
    };
    dialog.addEventListener('close',()=>clearInterval(timer));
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
    element('agentNames').onclick=event=>{
        const button=event.currentTarget;
        button.setAttribute('aria-pressed',String(button.getAttribute('aria-pressed')!=='true'));
    };
    element('agentTask').onsubmit=event=>{
        event.preventDefault();
        const permission=element('agentNames');
        const allowNames=permission.getAttribute('aria-pressed')==='true';
        permission.setAttribute('aria-pressed','false');
        act('agentRun',{task:element('agentPrompt').value,model:model.value,allowNames});
    };
}
