package megler;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Optional system activity over the same /sdcard (including linked Windows folders) as ExternalStorage. And what Android's Files is for where an app only wants files
 * shown (shown): "View downloads" (DownloadManager.ACTION_VIEW_DOWNLOADS), "Show in folder", the phone's files; a file tapped there opens as from any app (megler.Resolver).
 * Such an intent ended the app with ActivityNotFoundException until 0.1.0.1034.
 */
public final class DocumentPicker extends Activity {
    private static final String KEY = "android-picker";

    private static SharedPreferences preferences() {
        return ContextImpl.app().getSharedPreferences("megler-documents", MODE_PRIVATE);
    }

    static boolean enabled() { return preferences().getBoolean(KEY, Native.flag(KEY)); }
    static void setEnabled(boolean value) { preferences().edit().putBoolean(KEY, value).apply(); }

    static boolean accepts(Intent i) {
        String action = i.getAction();
        return i.getComponent() == null && i.getPackage() == null && Pickers.kind(i) != Pickers.NONE
            && (Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action) || Intent.ACTION_OPEN_DOCUMENT.equals(action)
                || Intent.ACTION_GET_CONTENT.equals(action));
    }

    /** The folder the intent asks to be shown, by its path under /sdcard; null for an intent that asks for no such thing. */
    static String shown(Intent i) {
        final String action = i.getAction(), type = i.getType();
        if (android.app.DownloadManager.ACTION_VIEW_DOWNLOADS.equals(action)) return android.os.Environment.DIRECTORY_DOWNLOADS;
        if (Intent.ACTION_MAIN.equals(action)) return i.hasCategory("android.intent.category.APP_FILES") ? "" : null;
        final Uri u = i.getData();
        if (u == null || !Intent.ACTION_VIEW.equals(action) && !"android.provider.action.BROWSE".equals(action)) return null;
        String rel = null;
        if (ExternalStorage.AUTHORITY.equals(u.getAuthority())) {
            if (u.getPathSegments().size() > 0 && "root".equals(u.getPathSegments().get(0))) return "";
            try { rel = ExternalStorage.relativeOf(DocumentsContract.isTreeUri(u) && u.getPathSegments().size() == 2 ? DocumentsContract.getTreeDocumentId(u) : DocumentsContract.getDocumentId(u)); }
            catch (IllegalArgumentException e) { return null; }
        } else if ("file".equals(u.getScheme()) && u.getPath() != null && (type == null || "resource/folder".equals(type) || "inode/directory".equals(type)
                || DocumentsContract.Document.MIME_TYPE_DIR.equals(type) || "*/*".equals(type))) {
            for (String top : new String[] { ExternalStorage.top().getPath(), "/sdcard", "/storage/emulated/0" })
                if (rel == null && (u.getPath() + "/").startsWith(top + "/")) rel = u.getPath().substring(top.length());
            while (rel != null && rel.startsWith("/")) rel = rel.substring(1);
            while (rel != null && rel.endsWith("/")) rel = rel.substring(0, rel.length() - 1);
        }
        return rel != null && validPath(rel) && new File(ExternalStorage.top(), rel).isDirectory() ? rel : null;
    }

    /* Where files are only shown: the folder it began at; else null. */
    private String shows;
    private boolean tree, multiple;
    private static final int WINDOWS = 911;
    private Button windows;
    private List<String> types;
    private String directory;
    private int generation;
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private final Rows rows = new Rows();
    private TextView path, status;
    private Button up, confirm, create;
    private ListView list;

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private Button button(String title, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(title);
        b.setOnClickListener(click);
        return b;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent i = getIntent();
        tree = Pickers.kind(i) == Pickers.FOLDER;
        multiple = !tree && i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        types = Pickers.types(i, Pickers.kind(i));
        shows = shown(i);
        if (shows != null) { multiple = false; types = java.util.Collections.singletonList("*/*"); }
        setTitle(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS.equals(i.getAction()) ? Words.of("Downloads") : shows != null ? Words.of("Files") : tree ? Words.of("Choose a folder") : Words.of("Open files"));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        page.setPadding(pad, pad, pad, pad);
        windows = button(Words.of("Browse with Windows"), v -> {
            if (!windows.isEnabled()) return;
            windows.setEnabled(false);
            if (!Pickers.windows(this, getIntent(), WINDOWS)) windows.setEnabled(true);
        });
        if (shows == null) page.addView(windows);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        up = button(Words.of("Up"), v -> parent());
        bar.addView(up);
        path = new TextView(this);
        path.setTextSize(16);
        path.setSingleLine(true);
        path.setEllipsize(android.text.TextUtils.TruncateAt.START);
        bar.addView(path, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(bar);
        status = new TextView(this);
        status.setPadding(pad, pad, pad, pad);
        page.addView(status);
        list = new ListView(this);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, view, position, id) -> choose(rows.getItem(position)));
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout actions = new LinearLayout(this);
        if (tree) {
            create = button(Words.of("New folder"), v -> newFolder());
            actions.addView(create);
        }
        if (tree || multiple) {
            confirm = button(Words.of("Use this folder"), v -> done());
            actions.addView(confirm, new LinearLayout.LayoutParams(0, -2, 1));
        }
        page.addView(actions);
        setContentView(page);
        if (state != null) selected.addAll(state.getStringArrayList("selected"));
        String initial = state != null ? state.getString("directory", "") : shows != null ? shows : Pickers.initialFolder(i);
        if (!validPath(initial)) initial = "";
        while (!initial.isEmpty() && !new File(ExternalStorage.top(), initial).isDirectory()) initial = parentOf(initial);
        open(initial);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("directory", directory);
        state.putStringArrayList("selected", new ArrayList<>(selected));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != WINDOWS) return;
        if (result == RESULT_OK && data != null) {
            setResult(result, data);
            finish();
        } else {
            windows.setEnabled(true);
        }
    }

    @Override public void onBackPressed() {
        if (directory.isEmpty() || directory.equals(shows)) finish();
        else parent();
    }

    private void parent() { open(parentOf(directory)); }
    static String parentOf(String rel) { return rel.substring(0, Math.max(0, rel.lastIndexOf('/'))); }

    // Only accept relative components, including for hints supplied by the calling app.
    static boolean validName(String s) {
        return !s.isEmpty() && !s.equals(".") && !s.equals("..") && s.indexOf('/') < 0
            && s.indexOf('\\') < 0 && s.indexOf(':') < 0 && s.indexOf(0) < 0;
    }

    static boolean validPath(String rel) {
        if (rel.isEmpty()) return true;
        for (String name : rel.split("/", -1)) if (!validName(name)) return false;
        return true;
    }

    static boolean matches(List<String> types, String mime) {
        return types.contains("*/*") || types.contains(mime) || types.contains(mime.substring(0, mime.indexOf('/') + 1) + "*");
    }

    private static final class Entry {
        final String name;
        final boolean folder;
        final long time;
        Entry(String name, boolean folder, long time) { this.name = name; this.folder = folder; this.time = time; }
    }

    private String relative(Entry e) { return directory.isEmpty() ? e.name : directory + "/" + e.name; }

    private void open(String rel) {
        directory = rel;
        int token = ++generation;
        up.setEnabled(!rel.isEmpty());
        path.setText(Words.of("Shared storage") + (rel.isEmpty() ? "" : " / " + rel));
        rows.entries.clear();
        rows.notifyDataSetChanged();
        status.setVisibility(View.VISIBLE);
        status.setText(Words.of("Loading…"));
        if (tree) create.setEnabled(false);
        if (confirm != null) confirm.setEnabled(false);
        final boolean newest = android.os.Environment.DIRECTORY_DOWNLOADS.equals(shows) && rel.equals(shows);
        // Linked folders can be slow. A late reply must not replace the new directory after Back or rotation.
        new Thread(() -> {
            ArrayList<Entry> entries = new ArrayList<>();
            boolean read = false;
            try {
                File[] files = new File(ExternalStorage.top(), rel).listFiles();
                if (files != null) {
                    for (File f : files) {
                        String name = f.getName();
                        if (!validName(name)) continue;
                        boolean folder = f.isDirectory();
                        if (folder || (!tree && f.isFile() && matches(types, Pickers.mimeOf(name))))
                            entries.add(new Entry(name, folder, newest ? f.lastModified() : 0));
                    }
                    /* (Of the downloads the last one first: it is what is looked for.) */
                    entries.sort((a, b) -> a.time != b.time ? Long.compare(b.time, a.time) : a.folder == b.folder ? a.name.compareToIgnoreCase(b.name) : a.folder ? -1 : 1);
                    read = true;
                }
            } catch (SecurityException ignored) {}
            final boolean ok = read;
            runOnUiThread(() -> {
                if (token != generation || isDestroyed() || isFinishing()) return;
                if (!ok) {
                    status.setText(Words.of("Cannot read this folder"));
                    return;
                }
                rows.entries.addAll(entries);
                rows.notifyDataSetChanged();
                list.setSelection(0);
                status.setText(Words.of("No matching items"));
                status.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
                if (tree) {
                    create.setEnabled(true);
                    confirm.setEnabled(true);
                } else if (multiple) updateCount();
            });
        }, "document-list").start();
    }

    private void choose(Entry entry) {
        String rel = relative(entry);
        if (entry.folder) { open(rel); return; }
        if (shows != null) {
            final Uri u = DocumentsContract.buildDocumentUri(ExternalStorage.AUTHORITY, ExternalStorage.idOf(rel));
            try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, Pickers.mimeOf(entry.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)); }
            catch (android.content.ActivityNotFoundException e) { Toast.makeText(this, Words.of("No app here opens this file"), Toast.LENGTH_SHORT).show(); }
            return;
        }
        if (!selected.add(rel)) selected.remove(rel);
        if (!multiple) { done(); return; }
        rows.notifyDataSetChanged();
        updateCount();
    }

    private void updateCount() {
        confirm.setText(Words.of("Open") + " (" + selected.size() + ")");
        confirm.setEnabled(!selected.isEmpty());
    }

    private void done() {
        if (tree) setResult(RESULT_OK, Pickers.treeResult(directory));
        else {
            ArrayList<Uri> uris = new ArrayList<>();
            for (String rel : selected)
                uris.add(DocumentsContract.buildDocumentUri(ExternalStorage.AUTHORITY, ExternalStorage.idOf(rel)));
            Intent data = Pickers.fileResult(getIntent().getAction(), uris, selected.toArray(new String[0]));
            if (Intent.ACTION_OPEN_DOCUMENT.equals(getIntent().getAction())) data.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            setResult(RESULT_OK, data);
        }
        finish();
    }

    private void newFolder() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle(Words.of("New folder")).setView(input)
            .setNegativeButton(Words.of("Cancel"), null)
            .setPositiveButton(Words.of("Create"), (dialog, which) -> {
                String name = input.getText().toString().trim();
                if (validName(name)) {
                    try {
                        String id = ExternalStorage.provider().createDocument(ExternalStorage.idOf(directory),
                                DocumentsContract.Document.MIME_TYPE_DIR, name);
                        open(ExternalStorage.relativeOf(id));
                        return;
                    } catch (java.io.IOException | IllegalArgumentException | IllegalStateException | SecurityException ignored) {}
                }
                Toast.makeText(this, Words.of("Cannot create folder"), Toast.LENGTH_SHORT).show();
            }).show();
    }

    private final class Rows extends BaseAdapter {
        final ArrayList<Entry> entries = new ArrayList<>();
        @Override public int getCount() { return entries.size(); }
        @Override public Entry getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convert, ViewGroup parent) {
            TextView row = convert == null ? new TextView(DocumentPicker.this) : (TextView) convert;
            Entry e = getItem(position);
            row.setTextSize(16);
            row.setPadding(dp(12), dp(14), dp(12), dp(14));
            row.setText(e.folder ? e.name + "  /" : !multiple ? e.name
                    : (selected.contains(relative(e)) ? "☑  " : "☐  ") + e.name);
            return row;
        }
    }
}
