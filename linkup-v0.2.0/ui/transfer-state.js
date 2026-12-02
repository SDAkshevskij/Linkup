export function mergeRemote(current, remote, key, scope) {
    if (current && current.state!=='synced') return undefined;
    if (remote.deleted_at) return current ? null : undefined;
    return {...remote,key,scope,state:'synced',everSynced:true};
}

export function acknowledgeUpload(current) {
    if (!current || !['new','delete'].includes(current.state)) return undefined;
    return {...current,everSynced:true,state:current.state==='new'?'synced':'delete'};
}

export function deleteLocally(current, allowRemote, timestamp) {
    if (!current || current.deleted_at) return undefined;
    if (current.scope==='local') return null;
    const abandonedUpload=!allowRemote&&current.kind==='file'&&current.state==='new'&&
        current.uploadProvider!==null;
    return {...current,deleted_at:timestamp,text_content:null,state:allowRemote?'delete':'hidden',
        ...(abandonedUpload?{abandonedUpload:true}:{})};
}

export function needsAttachmentCleanup(row, account, provider) {
    if(row.user_id!==account||row.kind!=='file'||!row.deleted_at||row.storage_deleted_at) return false;
    if(typeof row.drive_id!=='string') return false;
    if(row.drive_id==='pending:'+provider||row.drive_id.startsWith('pending:'+provider+':'))return true;
    return provider==='yandex'?row.drive_id.startsWith('yd:'):/^[a-zA-Z0-9_-]+$/.test(row.drive_id);
}

export function attachmentCleanupTarget(driveId) {
    if(!driveId.startsWith('pending:'))return {expected:driveId,provisional:false};
    const providerEnd=driveId.indexOf(':',8);
    return {expected:providerEnd<0?null:driveId.slice(providerEnd+1),provisional:true};
}

export function boundSession(session, config) {
    return session ? {...session, linkupProject:config.url, linkupAccount:config.email} : null;
}

export function sessionFits(session, config) {
    return !session?.linkupProject ||
        (session.linkupProject===config.url && session.linkupAccount===config.email);
}
