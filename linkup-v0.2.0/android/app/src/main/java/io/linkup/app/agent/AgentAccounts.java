package io.linkup.app.agent;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.CancellationSignal;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import io.linkup.engine.DonorRun;
import io.linkup.engine.ProfileMemory;
import io.linkup.workflows.WorkflowLibrary;
import io.linkup.app.WorkflowScheduler;
import com.phoneuse.service.LinkUpAccessibilityService;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class AgentAccounts implements AutoCloseable {
    private static final String USAGE = "https://chatgpt.com/settings/usage";
    private final Context context;
    private final AgentVault vault;
    private final AgentFileTool files;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Operation running;
    private volatile String result = "{}";
    private volatile String phase = "loading";
    private volatile String taskReport = "{}";
    private volatile boolean closed;
    private JSONObject document;

    public AgentAccounts(Context app) {
        this(app,new AgentVault(app.getApplicationContext()));
    }

    AgentAccounts(Context app, AgentVault accountVault) {
        context = app.getApplicationContext();
        vault = accountVault;
        files = new AgentFileTool(context);
        submit("loading", op -> {
            load();
            publish(op, "idle", new JSONArray());
        });
    }

    public JSONObject state() throws Exception {
        Operation op=running;
        AgentAppLaunch approval=op==null ? null : op.appLaunch;
        return new JSONObject(result).put("phase",phase).put("folder",files.allowed(files.selected()))
                .put("calendarPermission",calendarAllowed()).put("task",new JSONObject(taskReport))
                .put("screenSupported",android.os.Build.VERSION.SDK_INT>=34)
                .put("screenAccess",LinkUpAccessibilityService.available())
                .put("launchApproval",approval!=null && approval.matches(approval.id()) ? approval.view():null);
    }

    public void answerLaunch(Activity activity,String id,boolean approve,boolean observe) {
        activity.runOnUiThread(() -> {
            synchronized (this) {
                Operation op=running;
                AgentAppLaunch launch=op==null ? null : op.appLaunch;
                if (launch==null || !isCurrent(op) || !launch.matches(id)) return;
                if (!approve) { launch.decline(); return; }
                if (observe) {
                    op.screen=LinkUpAccessibilityService.begin(launch.packageName(),() -> isCurrent(op),() -> {
                        synchronized (this) { if (isCurrent(op)) cancel(); }
                    });
                    if (op.screen==null) { launch.decline(); return; }
                }
                if (!launch.approve(activity,id,() -> isCurrent(op))) op.closeScreen();
            }
        });
    }

    public boolean calendarAllowed() {
        return context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR)==PackageManager.PERMISSION_GRANTED;
    }

    public synchronized void connect(Activity activity, String clientId) {
        taskReport = "{}";
        submit("waiting_for_browser", op -> {
            load();
            JSONObject previous = clientId.isEmpty() ? null : profile(clientId);
            if (previous == null && profiles().length() >= 16) throw new Failure("Сначала выйдите из лишней регистрации.");
            String host = document.optString("host");
            String savedRegistration = previous == null ? document.optString("incompleteRegistration",null) : clientId;
            try (ChatGptLoopback loopback = new ChatGptLoopback()) {
                op.listen(loopback);
                ChatGptOAuth.Attempt attempt = ChatGptOAuth.start(loopback.redirectUri(),host,savedRegistration);
                activity.runOnUiThread(() -> {
                    if (!isCurrent(op)) return;
                    try { browse(activity,attempt.authorizationUri().toString()); }
                    catch (RuntimeException unavailable) {
                        op.browserFailed = true;
                        op.stopListening();
                    }
                });
                ChatGptOAuth.Grant grant;
                try { grant = loopback.receive(attempt,Duration.ofMinutes(5)); }
                catch (IOException failure) {
                    if (op.browserFailed) throw new Failure("Системный браузер недоступен.");
                    throw failure;
                }
                op.stopListening();
                if (grant.denied()) {
                    publish(op,"consent_declined",new JSONArray());
                    return;
                }
                JSONObject pending = new JSONObject()
                        .put("client",grant.clientId())
                        .put("login",true)
                        .put("nonce",attempt.nonce());
                if (previous != null) pending.put("subject",previous.getString("subject"));
                try {
                    attempt.exchange(grant, issued -> {
                        if (previous != null) return;
                        if (profiles().has(issued)) throw new Failure("Эта регистрация уже связана с другим входом.");
                        document.put("incompleteRegistration",issued);
                        save(op);
                    }, form -> savePending(op,pending,form));
                } catch (ChatGptHttp.ServiceError rejected) {
                    if (previous == null && "invalid_client".equals(rejected.code)) {
                        document.remove("incompleteRegistration");
                        save(op);
                    }
                    throw rejected;
                }
                finishPending(op);
                publish(op,"idle",new JSONArray());
            }
        });
    }

    public synchronized void select(String clientId) {
        taskReport = "{}";
        submit("switching",op -> {
            load();
            profile(clientId);
            document.put("active",clientId);
            save(op);
            publish(op,"idle",new JSONArray());
        });
    }

    public void models() {
        submit("loading_models",op -> {
            load();
            resumeRefresh(op);
            JSONObject profile = active();
            if (profile == null || !hasPlan(profile)) throw new Failure("Разрешите использование плана ChatGPT.");
            JSONObject usable = ensureFresh(op,profile);
            JSONArray catalog = ChatGptHttp.get(ChatGptHttp.MODELS,usable.getString("access"),op.cancellation)
                    .getJSONArray("models");
            if (catalog.length() > 512) throw new Failure("Каталог моделей превышает допустимый размер.");
            JSONArray visible = new JSONArray();
            for (int i=0; i<catalog.length(); i++) {
                JSONObject model = catalog.getJSONObject(i);
                if (!"list".equals(model.opt("visibility"))) continue;
                String slug = ChatGptIdentity.string(model,"slug"), label = ChatGptIdentity.string(model,"display_name");
                if (!slug.matches("[0-9A-Za-z._:-]{1,160}") || label.length() > 160) continue;
                visible.put(new JSONObject().put("id",slug).put("label",label));
            }
            publish(op,"idle",visible);
        });
    }

    public synchronized void signOut() {
        taskReport = "{}";
        submit("signing_out",op -> {
            load();
            JSONObject account = active();
            if (account == null) {
                publish(op,"idle",new JSONArray());
                return;
            }
            String refresh = account.optString("refresh");
            JSONObject pending = document.optJSONObject("pending");
            if (pending != null && account.getString("client").equals(pending.optString("client"))) {
                JSONObject pendingTokens = pending.optJSONObject("tokens");
                if (pendingTokens != null) refresh = pendingTokens.optString("refresh_token",refresh);
            }
            for (String field : new String[]{"access","refresh","id","scope","expires","earliest"}) account.remove(field);
            if (pending != null && account.getString("client").equals(pending.optString("client"))) {
                document.remove("pending");
            }
            save(op);
            publish(op,"signing_out",new JSONArray());
            boolean revoked = refresh.isEmpty();
            if (!revoked) {
                var fields = new LinkedHashMap<String,String>();
                fields.put("token",refresh);
                fields.put("token_type_hint","refresh_token");
                fields.put("client_id",account.getString("client"));
                for (int attempt=0; attempt<2 && !revoked; attempt++) {
                    try {
                        JSONObject configuration = ChatGptHttp.get(ChatGptHttp.DISCOVERY,null,op.cancellation);
                        String endpoint = configuration.getString("revocation_endpoint");
                        if (!ChatGptOAuth.ISSUER.equals(configuration.opt("issuer"))) throw new IOException("Invalid issuer");
                        ChatGptHttp.revoke(endpoint,fields,op.cancellation);
                        revoked = true;
                    } catch (ChatGptHttp.ServiceError rejected) {
                        if (rejected.status < 500) break;
                        op.cancellation.check();
                        Thread.sleep(500);
                    } catch (IOException unavailable) {
                        op.cancellation.check();
                        Thread.sleep(500);
                    } catch (org.json.JSONException | IllegalArgumentException unsupported) {
                        break;
                    }
                }
            }
            publish(op,revoked ? "idle" : "local_signout_only",new JSONArray());
        });
    }

    public void cancel() {
        submit("cancelled",op -> {
            load();
            publish(op,"cancelled",new JSONArray());
        });
    }

    public void manageUsage(Activity activity) {
        activity.runOnUiThread(() -> {
            try { browse(activity,USAGE); }
            catch (RuntimeException unavailable) { phase = "browser_unavailable"; }
        });
    }

    public void acceptFolder(Uri uri, int flags) {
        files.choose(uri,flags);
    }

    public void clearFolder() {
        cancel();
        files.clear();
    }

    public synchronized JSONObject memory(String expectedProfile, String action, long id, String text) throws Exception {
        String profile=new JSONObject(result).optString("active");
        if (closed || running != null || !ChatGptOAuth.issued(profile) || !profile.equals(expectedProfile)) {
            throw new Failure("Вернитесь к текущему аккаунту и снова откройте память.");
        }
        try (ProfileMemory memory=new ProfileMemory(context,profile)) {
            switch (action) {
                case "agentMemory": break;
                case "agentMemorySave":
                    if (id==0) memory.add(text);
                    else if (!memory.edit(id,text)) throw new Failure("Запись уже удалена.");
                    break;
                case "agentMemoryDelete":
                    if (!memory.delete(id)) throw new Failure("Запись уже удалена.");
                    break;
                default: throw new IllegalArgumentException("Неизвестная операция памяти.");
            }
            return new JSONObject().put("entries",memory.list());
        } catch (com.phoneuse.memory.SecretInMemoryException rejected) {
            throw new Failure("Уберите пароль, код или номер документа из записи.");
        } catch (android.database.SQLException storage) {
            throw new Failure("Не удалось открыть память на устройстве.");
        }
    }

    public synchronized JSONObject workflows(String action,JSONObject args,DonorRun.DayActivity activity) throws Exception {
        String scope=workflowScope(args.optString("account"));
        String id=args.optString("id");
        String version=args.optString("version");
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,scope)) {
            switch (action) {
                case "agentWorkflows": {
                    JSONArray entries=workflows.list();
                    for (int i=0;i<entries.length();i++) ensureScheduled(scope,entries.getJSONObject(i));
                    return new JSONObject().put("entries",entries);
                }
                case "agentWorkflowSave": {
                    JSONObject saved=workflows.save(id,version,args.getString("name"),args.getString("source"));
                    if (!id.isEmpty()) WorkflowScheduler.cancel(context,id,version);
                    return saved;
                }
                case "agentWorkflowApprove": return workflows.approve(id,version,args.getString("digest"));
                case "agentWorkflowDelete":
                    workflows.delete(id,version);
                    WorkflowScheduler.cancel(context,id,version);
                    return new JSONObject();
                case "agentWorkflowSchedule": {
                    JSONObject scheduled=workflows.schedule(id,version,args.getInt("minutes"));
                    WorkflowScheduler.cancel(context,id,version);
                    ensureScheduled(scope,scheduled);
                    return scheduled;
                }
                case "agentWorkflowRun":
                    runWorkflow(scope,id,version,workflows.approvedSource(id,version),activity);
                    return state();
                default: throw new IllegalArgumentException("Неизвестная операция сценария.");
            }
        }
    }

    private void ensureScheduled(String scope,JSONObject workflow) throws Exception {
        int interval=workflow.getInt("interval");
        if (!workflow.getBoolean("approved") || interval==0) return;
        WorkflowScheduler.ensure(context,scope,workflow.getString("id"),workflow.getString("version"),interval)
                .getResult().get(6,TimeUnit.SECONDS);
    }

    public static boolean isCurrentWorkflowScope(Context app,String scope) {
        try {
            String active=new AgentVault(app).read().optString("active");
            return scope.equals(active.isEmpty() ? "device-local" : active);
        } catch (Exception unavailable) {
            return false;
        }
    }

    private String workflowScope(String expectedProfile) throws Exception {
        String profile=new JSONObject(result).optString("active");
        if (closed || running != null || !expectedProfile.equals(profile)) {
            throw new Failure("Откройте сценарии заново после завершения текущего действия.");
        }
        return profile.isEmpty() ? "device-local" : profile;
    }

    private void runWorkflow(String scope,String id,String version,String source,DonorRun.DayActivity activity) {
        taskReport="{}";
        submit("running_workflow",op -> {
            JSONArray trace=new JSONArray();
            String result;
            try {
                result=DonorRun.runLocal(context,source,() -> isCurrent(op),step -> {
                    try {
                        trace.put(new JSONObject().put("workflowStep",step));
                        report(op,new JSONObject().put("actions",trace));
                    } catch (Exception cancelled) {
                        throw new java.util.concurrent.CancellationException("Workflow stopped");
                    }
                },activity);
            } catch (IllegalStateException | IllegalArgumentException failed) {
                recordWorkflow(op,scope,id,version,null);
                throw new Failure("Сценарий остановился на шаге "+Math.max(1,trace.length())+".");
            }
            recordWorkflow(op,scope,id,version,result);
            report(op,new JSONObject().put("actions",trace).put("localResult",new JSONTokener(result).nextValue()));
            synchronized (this) {
                if (isCurrent(op)) phase="workflow_completed";
            }
        });
    }

    private synchronized void recordWorkflow(Operation op,String scope,String id,String version,String result) throws Exception {
        if (!isCurrent(op)) return;
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,scope)) {
            workflows.recordManualRun(id,version,result);
        }
    }

    public void run(String prompt, String model, boolean allowNames, String memoryProfile,
                    String activityProfile, DonorRun.DayActivity activity, String calendarProfile, String appsProfile) {
        if (prompt.trim().isEmpty() || prompt.length()>8000 || !model.matches("[0-9A-Za-z._:-]{1,160}")) {
            throw new IllegalArgumentException("Проверьте задачу и модель.");
        }
        Uri allowedFolder = allowNames ? files.selected() : null;
        submit("running",op -> {
            load();
            resumeRefresh(op);
            JSONObject account = active();
            if (account == null || !hasPlan(account)) throw new Failure("Сначала подключите план ChatGPT.");
            String profileId=account.getString("client");
            boolean shareCalendar=!calendarProfile.isEmpty();
            boolean shareApps=!appsProfile.isEmpty();
            if ((!memoryProfile.isEmpty() && !memoryProfile.equals(profileId))
                    || (!activityProfile.isEmpty() && !activityProfile.equals(profileId))
                    || (shareCalendar && !calendarProfile.equals(profileId))
                    || (shareApps && !appsProfile.equals(profileId))) {
                throw new Failure("Заново подтвердите доступ к данным для текущего аккаунта.");
            }
            if (shareCalendar && !calendarAllowed()) throw new Failure("Разрешение Android на чтение календаря отозвано.");
            JSONArray models = new JSONObject(result).optJSONArray("models");
            boolean eligible = false;
            if (models != null) {
                for (int i=0;i<models.length();i++) {
                    if (model.equals(models.getJSONObject(i).opt("id"))) eligible = true;
                }
            }
            if (!eligible) throw new Failure("Обновите список доступных моделей.");
            if (allowNames && !files.allowed(allowedFolder)) throw new Failure("Выберите доступную папку.");
            JSONObject usable = ensureFresh(op, account);
            try (ProfileMemory memory=memoryProfile.isEmpty() ? null : new ProfileMemory(context,memoryProfile)) {
                runTask(op,prompt,model,usable.getString("access"),allowedFolder,memory,
                        activityProfile.isEmpty() ? null : activity,
                        shareCalendar ? () -> isCurrent(op) && calendarAllowed() : null,shareApps);
            }
            synchronized (this) {
                if (isCurrent(op)) phase = "completed";
            }
        });
    }

    private void runTask(Operation op,String prompt,String model,String access,Uri folder,
                         ProfileMemory memory,DonorRun.DayActivity activity,DonorRun.TaskGrant calendarGrant,
                         boolean shareApps) throws Exception {
        JSONArray trace = new JSONArray();
        report(op,new JSONObject().put("actions",trace));
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
        var failure=new java.util.concurrent.atomic.AtomicReference<Exception>();
        var draft=new java.util.concurrent.atomic.AtomicReference<String>();
        boolean windowTools=shareApps && LinkUpAccessibilityService.available();
        String answer;
        try {
            answer=DonorRun.run(context,model,prompt,request -> {
                try {
                    op.cancellation.check();
                    if (folder != null && !files.allowed(folder)) throw new IOException("Folder grant withdrawn");
                    if (op.observedScreen) {
                        verifyScreenDisclosure(op);
                    }
                    String completed=ChatGptResponses.run(access,new JSONObject(request),op.cancellation,deadline).toString();
                    failure.set(null);
                    return completed;
                } catch (Exception error) {
                    failure.set(error);
                    throw new IllegalStateException("Model exchange failed");
                }
            }, description -> {
                try {
                    trace.put(new JSONObject().put("description",description).put("requested",true));
                    report(op,new JSONObject().put("actions",trace));
                } catch (Exception cancelled) {
                    throw new java.util.concurrent.CancellationException("Agent task cancelled");
                }
            }, folder==null ? null : query -> {
                try {
                    op.cancellation.check();
                    JSONObject observed=files.search(folder,query,op.fileCancellation);
                    op.cancellation.check();
                    trace.put(new JSONObject().put("description","Файлы из разрешённой папки").put("result",observed));
                    report(op,new JSONObject().put("actions",trace));
                    return observed.toString();
                } catch (Exception rejected) {
                    throw new IllegalStateException("File observation unavailable");
                }
            }, draft::set,memory,activity,() -> isCurrent(op),calendarGrant,shareApps,
                    shareApps ? packageName -> requestLaunch(op,packageName) : null,
                    windowTools ? () -> observeApp(op) : null,
                    windowTools ? (snapshot,element) -> appAction(op,trace,"Нажатие в разрешённом приложении",
                            screen -> screen.click(snapshot,element)) : null,
                    windowTools ? (snapshot,element,text) -> appAction(op,trace,"Ввод в разрешённом приложении",
                            screen -> screen.enterText(snapshot,element,text)) : null);
        } catch (IllegalStateException failed) {
            if (failure.get()!=null) throw failure.get();
            throw new Failure("Не удалось завершить задачу. Уточните цель или повторите попытку.");
        }
        report(op,new JSONObject().put("actions",trace).put("text",answer).put("draft",draft.get()));
    }

    private void verifyScreenDisclosure(Operation op) throws Failure {
        var screen=op.screen;
        if (screen!=null) {
            try {
                screen.verifyDisclosure();
                return;
            } catch (IllegalStateException unavailable) {
                // The live window or its consent changed after the last observation.
            }
        }
        throw new Failure("Доступ к окну завершён. Начните новую задачу для этого приложения.");
    }

    private String requestLaunch(Operation op,String packageName) {
        AgentAppLaunch launch;
        synchronized (this) {
            if (!isCurrent(op) || op.launchCount>=3 || op.screen!=null) return "unavailable";
            op.launchCount++;
            try { launch=AgentAppLaunch.prepare(context,packageName); }
            catch (IllegalArgumentException unavailable) { return "unavailable"; }
            op.appLaunch=launch;
        }
        try { return launch.result(); }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return "cancelled";
        } finally {
            op.appLaunch=null;
        }
    }

    private String observeApp(Operation op) {
        var screen=op.screen;
        if (!isCurrent(op) || screen==null) return "ERROR: no approved foreground app session";
        try {
            String result=screen.observe();
            op.observedScreen=true;
            return result;
        } catch (IllegalStateException unavailable) {
            return "ERROR: the approved non-secure app window is unavailable";
        }
    }

    private String appAction(Operation op,JSONArray trace,String description,
                             java.util.function.Function<LinkUpAccessibilityService.AppScreenSession,String> action) {
        var screen=op.screen;
        if (!isCurrent(op) || screen==null) return "unavailable";
        String outcome;
        try { outcome=action.apply(screen); }
        catch (IllegalStateException unavailable) { outcome="window_unavailable"; }
        try {
            trace.put(new JSONObject().put("description",description).put("appActionOutcome",outcome));
            report(op,new JSONObject().put("actions",trace));
            return outcome;
        } catch (Exception cancelled) {
            throw new java.util.concurrent.CancellationException("Agent task cancelled");
        }
    }

    private synchronized void report(Operation op,JSONObject report) throws IOException {
        if (!isCurrent(op)) throw new IOException("Agent task cancelled");
        taskReport = report.toString();
    }

    private void resumeRefresh(Operation op) throws Exception {
        JSONObject pending = document.optJSONObject("pending");
        JSONObject account = active();
        if (pending != null && account != null && !pending.optBoolean("login")
                && account.getString("client").equals(pending.optString("client"))) finishPending(op);
    }

    private static void browse(Activity activity, String address) {
        activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE));
    }

    private void load() throws Exception {
        if (document != null) return;
        JSONObject restored = vault.read();
        if (!restored.has("host")) {
            restored.put("host","urn:uuid:"+UUID.randomUUID()).put("profiles",new JSONObject());
            vault.write(restored);
        }
        document = restored;
    }

    private JSONObject profiles() throws Exception { return document.getJSONObject("profiles"); }

    private JSONObject profile(String clientId) throws Exception {
        if (!ChatGptOAuth.issued(clientId)) throw new Failure("Регистрация ChatGPT не найдена.");
        JSONObject profile = profiles().optJSONObject(clientId);
        if (profile == null) throw new Failure("Регистрация ChatGPT не найдена.");
        return profile;
    }

    private JSONObject active() throws Exception {
        String clientId = document.optString("active");
        return clientId.isEmpty() ? null : profile(clientId);
    }

    private void savePending(Operation op, JSONObject pending, Map<String,String> form) throws Exception {
        JSONObject tokens = ChatGptHttp.token(form,op.cancellation);
        pending.put("tokens",tokens).put("received",Instant.now().getEpochSecond());
        document.put("pending",pending);
        save(op);
    }

    private void finishPending(Operation op) throws Exception {
        JSONObject pending = document.optJSONObject("pending");
        if (pending == null) return;
        JSONObject tokens = pending.getJSONObject("tokens");
        String clientId = pending.getString("client");
        long received = pending.getLong("received");
        JSONObject previous = profiles().optJSONObject(clientId);
        String expectedSubject = pending.optString("subject");
        String token = tokens.optString("id_token");
        String subject = expectedSubject;
        String email = previous == null ? "" : previous.optString("email");
        if (!token.isEmpty()) {
            JSONObject jwks = ChatGptHttp.get(ChatGptHttp.KEYS,null,op.cancellation);
            ChatGptIdentity.Identity identity;
            try {
                identity = ChatGptIdentity.verify(token,jwks,clientId,
                        pending.has("nonce") ? pending.getString("nonce") : null,Instant.now().getEpochSecond());
                if (!expectedSubject.isEmpty() && !expectedSubject.equals(identity.subject())) {
                    throw new IllegalArgumentException("Account changed");
                }
            } catch (IllegalArgumentException invalid) {
                document.remove("pending");
                save(op);
                throw new Failure("Не удалось подтвердить аккаунт ChatGPT.");
            }
            subject = identity.subject();
            email = identity.email();
        } else if (pending.optBoolean("login") || expectedSubject.isEmpty()) {
            document.remove("pending");
            save(op);
            throw new Failure("ChatGPT не вернул подтверждённый аккаунт.");
        }
        if (previous != null && !previous.getString("subject").equals(subject)) {
            document.remove("pending");
            save(op);
            throw new Failure("Возврат относится к другому аккаунту ChatGPT.");
        }
        String access = ChatGptIdentity.string(tokens,"access_token");
        if (!"Bearer".equalsIgnoreCase(tokens.optString("token_type")) || !access.matches("[!-~]{1,32768}")) {
            throw new Failure("ChatGPT вернул неподдерживаемые учётные данные.");
        }
        long expiresIn = tokens.optLong("expires_in",-1);
        if (expiresIn < 1 || expiresIn > 24*60*60) throw new Failure("Неизвестный срок действия токена ChatGPT.");
        boolean login = pending.optBoolean("login");
        String scope = tokens.optString("scope",login || previous == null ? "" : previous.optString("scope"));
        String refresh = tokens.optString("refresh_token");
        JSONObject next = new JSONObject().put("client",clientId).put("subject",subject).put("email",email)
                .put("access",access).put("refresh",refresh).put("scope",scope).put("expires",received+expiresIn)
                .put("earliest",tokens.optLong("earliest_refresh_at",0));
        next.put("id",token.isEmpty() && previous != null ? previous.optString("id") : token);
        profiles().put(clientId,next);
        if (login) {
            document.put("active",clientId);
            if (clientId.equals(document.optString("incompleteRegistration"))) document.remove("incompleteRegistration");
        }
        document.remove("pending");
        save(op);
    }

    private JSONObject ensureFresh(Operation op, JSONObject current) throws Exception {
        long now = Instant.now().getEpochSecond();
        long expires = current.getLong("expires");
        long earliest = current.optLong("earliest");
        if (expires > now+60 || (expires > now && earliest > now)) return current;
        if (earliest > now) throw new Failure("ChatGPT пока не разрешает обновить эту сессию.");
        String token = current.optString("refresh");
        if (token.isEmpty()) throw new Failure("Войдите в ChatGPT повторно.");
        var fields = new LinkedHashMap<String,String>();
        fields.put("grant_type","refresh_token");
        fields.put("client_id",current.getString("client"));
        fields.put("refresh_token",token);
        fields.put("resource",ChatGptOAuth.RESOURCE);
        JSONObject pending = new JSONObject().put("client",current.getString("client"))
                .put("subject",current.getString("subject"));
        savePending(op,pending,fields);
        finishPending(op);
        JSONObject next = active();
        if (next == null || !hasPlan(next)) throw new Failure("Разрешите использование плана ChatGPT.");
        return next;
    }

    private static boolean hasPlan(JSONObject account) {
        var granted = java.util.Arrays.asList(account.optString("scope").split("\\s+"));
        return granted.contains(ChatGptOAuth.PLAN_SCOPE) && granted.contains("resource.invoke")
                && !account.optString("access").isEmpty();
    }

    private synchronized void save(Operation op) throws Exception {
        if (!isCurrent(op)) {
            document = null;
            throw new IOException("ChatGPT operation cancelled");
        }
        try { vault.write(document); }
        catch (Exception failure) {
            document = null;
            throw failure;
        }
    }

    private synchronized void publish(Operation op, String nextPhase, JSONArray models) throws Exception {
        if (!isCurrent(op)) return;
        JSONObject account = active();
        JSONArray list = new JSONArray();
        var ids = profiles().keys();
        while (ids.hasNext()) {
            JSONObject profile = profile(ids.next());
            list.put(new JSONObject().put("id",profile.getString("client")).put("email",profile.optString("email"))
                    .put("connected",!profile.optString("access").isEmpty()).put("plan",hasPlan(profile)));
        }
        result = new JSONObject().put("accounts",list).put("active",account == null ? "" : account.getString("client"))
                .put("plan",account != null && hasPlan(account)).put("models",models).toString();
        phase = nextPhase;
    }

    private boolean isCurrent(Operation op) { return !closed && running == op; }

    private synchronized void submit(String initial, Work work) {
        if (closed) return;
        Operation previous = running;
        Operation op = new Operation();
        running = op;
        phase = initial;
        if (previous != null) previous.cancel();
        worker.execute(() -> {
            if (!isCurrent(op)) return;
            try { work.run(op); }
            catch (Exception error) {
                synchronized (this) {
                    document = null;
                    if (isCurrent(op)) phase = resultCode(error);
                }
            } finally {
                op.closeScreen();
                synchronized (this) {
                    if (running == op) running = null;
                }
            }
        });
    }

    private static String resultCode(Exception error) {
        if (error instanceof ChatGptHttp.ServiceError remote) {
            if ("invalid_grant".equals(remote.code) || "invalid_client".equals(remote.code) || remote.status == 401) {
                return "awaiting_sign_in";
            }
            if (remote.status == 403) return "access_denied";
            if (remote.status == 429) return "rate_limited";
        }
        if (error instanceof Failure failure) return failure.getMessage();
        return error instanceof IOException ? "network_error" : "storage_or_identity_error";
    }

    @Override public synchronized void close() {
        closed = true;
        if (running != null) running.cancel();
        worker.shutdownNow();
    }

    private interface Work { void run(Operation op) throws Exception; }
    private static final class Failure extends Exception {
        Failure(String message) { super(message); }
    }

    private static final class Operation {
        final ChatGptHttp.Cancellation cancellation = new ChatGptHttp.Cancellation();
        final CancellationSignal fileCancellation = new CancellationSignal();
        volatile boolean browserFailed;
        volatile AgentAppLaunch appLaunch;
        volatile LinkUpAccessibilityService.AppScreenSession screen;
        volatile boolean observedScreen;
        int launchCount;
        private ChatGptLoopback loopback;
        private boolean stopped;

        synchronized void listen(ChatGptLoopback listener) throws IOException {
            if (stopped) throw new IOException("ChatGPT operation cancelled");
            loopback = listener;
        }
        synchronized void stopListening() {
            if (loopback == null) return;
            try { loopback.close(); } catch (IOException ignored) { }
            loopback = null;
        }
        synchronized void cancel() {
            stopped = true;
            closeScreen();
            AgentAppLaunch launch=appLaunch;
            if (launch!=null) launch.decline();
            stopListening();
            fileCancellation.cancel();
            cancellation.cancel();
        }

        void closeScreen() {
            var current=screen;
            screen=null;
            if (current!=null) current.close();
        }
    }
}
