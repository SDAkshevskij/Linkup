package io.linkup.app.agent;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class AgentFileTool {
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final String ID = DocumentsContract.Document.COLUMN_DOCUMENT_ID;
    private static final String NAME = DocumentsContract.Document.COLUMN_DISPLAY_NAME;
    private static final String MIME = DocumentsContract.Document.COLUMN_MIME_TYPE;
    private static final String DIR = DocumentsContract.Document.MIME_TYPE_DIR;
    private static final String[] COLUMNS = {ID,NAME,MIME};
    private final ContentResolver resolver;
    private final android.content.SharedPreferences prefs;

    AgentFileTool(Context context) {
        resolver = context.getContentResolver();
        prefs = context.getSharedPreferences("agent-file-scope",Context.MODE_PRIVATE);
    }

    void choose(Uri tree, int flags) {
        if (tree == null || !"content".equals(tree.getScheme()) || !DocumentsContract.isTreeUri(tree)
                || (flags & READ)==0) throw new IllegalArgumentException("Invalid document grant");
        resolver.takePersistableUriPermission(tree,READ);
        Uri old = selected();
        if (!prefs.edit().putString("tree",tree.toString()).commit()) {
            if (!tree.equals(old)) release(tree);
            throw new IllegalStateException("File grant could not be saved");
        }
        if (old!=null && !old.equals(tree)) release(old);
    }

    void clear() {
        Uri old = selected();
        if (prefs.edit().remove("tree").commit() && old != null) release(old);
    }

    private void release(Uri tree) {
        try { resolver.releasePersistableUriPermission(tree,READ); }
        catch (SecurityException unavailable) { /* Already revoked at the provider. */ }
    }

    Uri selected() {
        String value = prefs.getString("tree","");
        return value.isEmpty() ? null : Uri.parse(value);
    }

    boolean allowed(Uri expected) {
        if (expected==null || !expected.equals(selected())) return false;
        for (var permission : resolver.getPersistedUriPermissions()) {
            if (permission.isReadPermission() && expected.equals(permission.getUri())) return true;
        }
        return false;
    }

    JSONObject search(Uri tree, String query, CancellationSignal cancellation) throws Exception {
        if (query.trim().isEmpty() || query.length()>120) throw new IllegalArgumentException("Invalid search text");
        if (!allowed(tree)) throw new SecurityException("Folder access was withdrawn");
        long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
        String needle = normalize(query.trim());
        var dirs = new ArrayDeque<Directory>();
        var seen = new HashSet<String>();
        dirs.add(new Directory(DocumentsContract.getTreeDocumentId(tree),0));
        JSONArray names = new JSONArray();
        int entries = 0;
        boolean limited = false, partial = false;
        while (!dirs.isEmpty() && !limited) {
            cancellation.throwIfCanceled();
            if (System.nanoTime()>deadline) { limited=true; break; }
            Directory folder = dirs.removeFirst();
            if (!seen.add(folder.id)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder.id);
            try (Cursor cursor = resolver.query(children,COLUMNS,null,null,null,cancellation)) {
                if (cursor==null) { partial=true; continue; }
                while (cursor.moveToNext()) {
                    cancellation.throwIfCanceled();
                    if (++entries>2500 || System.nanoTime()>deadline || names.length()>=20) {
                        limited=true;
                        break;
                    }
                    String id=cursor.getString(0), name=cursor.getString(1), mime=cursor.getString(2);
                    if (id==null || id.length()>4096 || name==null) continue;
                    if (DIR.equals(mime)) {
                        if (folder.depth<5) dirs.addLast(new Directory(id,folder.depth+1));
                        else partial=true;
                        continue;
                    }
                    if (name.length()<=255 && normalize(name).contains(needle)) names.put(name);
                }
            }
        }
        cancellation.throwIfCanceled();
        if (!allowed(tree)) throw new SecurityException("Folder access was withdrawn");
        return new JSONObject().put("names",names).put("limited",limited||partial);
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private record Directory(String id,int depth) {}
}
