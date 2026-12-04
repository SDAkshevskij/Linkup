// Browser networking reports the first observable progress or headers, not TCP/TLS timing.
export const transferLimits = () => ({connect: 30_000, idle: 120_000, total: 45 * 60_000});

export async function withinTransfer(lifetime, limits, operation, caller) {
    const controller = new AbortController();
    let rejectStop, phaseTimer;
    const stop = new Promise((_, reject) => { rejectStop = reject; });
    const abort = error => {
        if (controller.signal.aborted) return;
        rejectStop(error);
        controller.abort();
    };
    const timeout = (phase, message) => Object.assign(new Error(message), {phase, status: 408});
    const disconnected = () => abort(new Error('Передача отменена'));
    const arm = (delay, error) => {
        clearTimeout(phaseTimer);
        phaseTimer = setTimeout(() => abort(error), delay);
    };
    const progress = () => {
        if (controller.signal.aborted) return;
        arm(limits.idle, timeout('idle', 'Передача остановилась: нет прогресса'));
    };
    const sources = [...new Set([lifetime, caller].filter(Boolean))];
    for (const signal of sources) signal.addEventListener('abort', disconnected, {once: true});
    arm(limits.connect, timeout('connect', 'Не удалось начать передачу вовремя'));
    const total = setTimeout(() => abort(timeout('total', 'Истекло общее время передачи')), limits.total);
    try {
        if (sources.some(signal => signal.aborted)) disconnected();
        return await Promise.race([stop,
            controller.signal.aborted ? stop : operation({signal: controller.signal, progress})]);
    } finally {
        clearTimeout(total);
        clearTimeout(phaseTimer);
        for (const signal of sources) signal.removeEventListener('abort', disconnected);
        controller.abort();
    }
}

export async function receiveFile(response, transfer, sink) {
    transfer.progress();
    if (!response.body) {
        if (!sink) return response.blob();
        if (response.status === 204 || response.headers.get('Content-Length') === '0') return;
        throw new Error('Поток скачивания недоступен');
    }
    const reader = response.body.getReader();
    const cancel = () => reader.cancel().catch(() => {});
    transfer.signal.addEventListener('abort', cancel, {once: true});
    try {
        const next = async () => {
            const result = await reader.read();
            if (transfer.signal.aborted) throw new Error('Передача отменена');
            if (result.value?.byteLength) transfer.progress();
            return result;
        };
        if (sink) {
            for (;;) {
                const {done, value} = await next();
                if (done) return;
                await sink(value);
            }
        }
        // Let Chromium's Blob storage spool the bytes. Keep JavaScript at one read at a time.
        return await new Response(new ReadableStream({
            async pull(output) {
                const {done, value} = await next();
                if (done) output.close();
                else output.enqueue(value);
            },
            cancel
        }), {headers: {'Content-Type': response.headers.get('Content-Type') || 'application/octet-stream'}}).blob();
    } finally {
        transfer.signal.removeEventListener('abort', cancel);
        cancel();
        reader.releaseLock();
    }
}

export function uploadWithProgress(url, file, transfer, {headers = {}, update}) {
    return new Promise((resolve, reject) => {
        const xhr = new XMLHttpRequest();
        const abort = () => xhr.abort();
        const finish = (error, response) => {
            transfer.signal.removeEventListener('abort', abort);
            if (error) reject(error);
            else resolve(response);
        };
        xhr.open('PUT', url);
        for (const [name, value] of Object.entries(headers)) xhr.setRequestHeader(name, value);
        let sent = 0;
        xhr.upload.onprogress = event => {
            if (event.loaded > sent) {
                sent = event.loaded;
                transfer.progress();
                update(event.loaded);
            }
        };
        xhr.upload.onload = transfer.progress;
        xhr.onload = () => {
            if (!xhr.responseURL || new URL(xhr.responseURL).origin !== new URL(url).origin) {
                finish(new Error('Неожиданный адрес ответа хранилища'));
                return;
            }
            const range = xhr.getResponseHeader('Range');
            const body = [204, 205, 304].includes(xhr.status) ? null : xhr.responseText;
            finish(null, new Response(body, {status: xhr.status, headers: range ? {Range: range} : {}}));
        };
        xhr.onerror = () => finish(new TypeError('Не удалось передать файл'));
        xhr.onabort = () => finish(new Error('Передача отменена'));
        if (transfer.signal.aborted) finish(new Error('Передача отменена'));
        else {
            transfer.signal.addEventListener('abort', abort, {once: true});
            try { xhr.send(file); } catch (error) { finish(error); }
        }
    });
}
