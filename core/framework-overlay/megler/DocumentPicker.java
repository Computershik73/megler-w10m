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
import java.util.Locale;

/** Optional system activity over the same /sdcard (including linked Windows folders) as ExternalStorage. */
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

    static String label(String en, String zh) { return "zh".equals(Locale.getDefault().getLanguage()) ? zh : en; }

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
        setTitle(tree ? label("Choose a folder", "选择文件夹") : label("Open files", "打开文件"));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        page.setPadding(pad, pad, pad, pad);
        windows = button(label("Browse with Windows", "使用 Windows 浏览"), v -> {
            if (!windows.isEnabled()) return;
            windows.setEnabled(false);
            if (!Pickers.windows(this, getIntent(), WINDOWS)) windows.setEnabled(true);
        });
        page.addView(windows);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        up = button(label("Up", "上一级"), v -> parent());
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
            create = button(label("New folder", "新建文件夹"), v -> newFolder());
            actions.addView(create);
        }
        if (tree || multiple) {
            confirm = button(label("Use this folder", "使用此文件夹"), v -> done());
            actions.addView(confirm, new LinearLayout.LayoutParams(0, -2, 1));
        }
        page.addView(actions);
        setContentView(page);
        if (state != null) selected.addAll(state.getStringArrayList("selected"));
        String initial = state == null ? Pickers.initialFolder(i) : state.getString("directory", "");
        if (!validPath(initial)) initial = "";
        if (!initial.isEmpty() && !new File(ExternalStorage.top(), initial).isDirectory()) initial = parentOf(initial);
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
        if (directory.isEmpty()) finish();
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
        Entry(String name, boolean folder) { this.name = name; this.folder = folder; }
    }

    private String relative(Entry e) { return directory.isEmpty() ? e.name : directory + "/" + e.name; }

    private void open(String rel) {
        directory = rel;
        int token = ++generation;
        up.setEnabled(!rel.isEmpty());
        path.setText(label("Shared storage", "共享存储") + (rel.isEmpty() ? "" : " / " + rel));
        rows.entries.clear();
        rows.notifyDataSetChanged();
        status.setVisibility(View.VISIBLE);
        status.setText(label("Loading…", "正在加载…"));
        if (tree) create.setEnabled(false);
        if (confirm != null) confirm.setEnabled(false);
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
                            entries.add(new Entry(name, folder));
                    }
                    entries.sort((a, b) -> a.folder == b.folder ? a.name.compareToIgnoreCase(b.name) : a.folder ? -1 : 1);
                    read = true;
                }
            } catch (SecurityException ignored) {}
            final boolean ok = read;
            runOnUiThread(() -> {
                if (token != generation || isDestroyed() || isFinishing()) return;
                if (!ok) {
                    status.setText(label("Cannot read this folder", "无法读取此文件夹"));
                    return;
                }
                rows.entries.addAll(entries);
                rows.notifyDataSetChanged();
                list.setSelection(0);
                status.setText(label("No matching items", "没有符合条件的项目"));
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
        if (!selected.add(rel)) selected.remove(rel);
        if (!multiple) { done(); return; }
        rows.notifyDataSetChanged();
        updateCount();
    }

    private void updateCount() {
        confirm.setText(label("Open", "打开") + " (" + selected.size() + ")");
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
        new AlertDialog.Builder(this).setTitle(label("New folder", "新建文件夹")).setView(input)
            .setNegativeButton(label("Cancel", "取消"), null)
            .setPositiveButton(label("Create", "创建"), (dialog, which) -> {
                String name = input.getText().toString().trim();
                if (validName(name)) {
                    try {
                        String id = ExternalStorage.provider().createDocument(ExternalStorage.idOf(directory),
                                DocumentsContract.Document.MIME_TYPE_DIR, name);
                        open(ExternalStorage.relativeOf(id));
                        return;
                    } catch (java.io.IOException | IllegalArgumentException | IllegalStateException | SecurityException ignored) {}
                }
                Toast.makeText(this, label("Cannot create folder", "无法创建文件夹"), Toast.LENGTH_SHORT).show();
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
