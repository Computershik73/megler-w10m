package megler.test.saftree;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;

/** Interactive counterpart to pickers' simulated OPEN_DOCUMENT_TREE on a real device. */
public class Main extends Activity {
    private TextView report;
    private Button choose;
    private Uri samples;
    private final ArrayList<Uri> created = new ArrayList<>();
    private String step;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        Button settings = new Button(this);
        settings.setText("应用信息 · 切换 Android 文件选择器");
        settings.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                        Uri.fromParts("package", getPackageName(), null)));
            }
        });
        panel.addView(settings);
        Button single = new Button(this);
        single.setText("选择一张图片");
        single.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pickAndroid(new Intent(Intent.ACTION_GET_CONTENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 2);
            }
        });
        panel.addView(single);
        Button many = new Button(this);
        many.setText("跨目录多选图片和 PDF");
        many.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pickAndroid(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "image/*", "application/pdf" })
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 3);
            }
        });
        panel.addView(many);
        choose = new Button(this);
        choose.setText("选择测试文件夹");
        panel.addView(choose);
        report = new TextView(this);
        report.setTextSize(17);
        panel.addView(report);
        setContentView(scroll);
        single.setEnabled(false);
        many.setEnabled(false);
        try {
            prepareSamples();
            single.setEnabled(true);
            many.setEnabled(true);
            report.setText("✓ 已准备样本。请先在应用信息中开启 Android 文件选择器。\n"
                    + "单选 first.png。多选先勾选 first.png，再进 More 勾选 sample.pdf，点打开。");
        } catch (Exception e) { report.setText("准备样本失败 " + e); }
        choose.setEnabled(false);
        try {
            final Intent pick = getSystemService(StorageManager.class).getPrimaryStorageVolume().createOpenDocumentTreeIntent();
            Uri initial = pick.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI);
            require(DocumentsContract.buildRootUri("com.android.externalstorage.documents", "primary").equals(initial)
                    && pick.getBooleanExtra("android.provider.extra.SHOW_ADVANCED", false), "初始 URI 异常");
            line("\n✓ 存储卷初始 URI。目录测试请新建一个空文件夹。");
            choose.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pickAndroid(pick, 1); }
            });
            choose.setEnabled(true);
        } catch (Exception e) { report.setText("存储卷失败 " + e); }
    }

    // This device test must not fall through to the Windows picker when the switch is off.
    private void pickAndroid(Intent intent, int request) {
        if (!getSharedPreferences("megler-documents", MODE_PRIVATE).getBoolean("android-picker", false)) {
            report.setText("请先点击应用信息，开启 Android 文件选择器后返回。");
            return;
        }
        if (request != 1) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, samples);
        startActivityForResult(intent, request);
    }

    private void prepareSamples() throws IOException {
        File external = getExternalFilesDir(null);
        require(external != null, "共享存储不可用");
        File base = new File(external, "PickerTest");
        File more = new File(base, "More");
        require(more.mkdirs() || more.isDirectory(), "无法创建样本目录");
        sample(base, "first.png");
        sample(more, "second.png");
        sample(more, "sample.pdf");
        sample(base, "hidden.txt");
        samples = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                "primary:Android/data/" + getPackageName() + "/files/PickerTest");
    }

    private void sample(File folder, String name) throws IOException {
        File file = new File(folder, name);
        if (file.createNewFile()) {
            try (InputStream in = getAssets().open(name); OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[1024];
                for (int n; (n = in.read(buffer)) > 0;) out.write(buffer, 0, n);
            } catch (IOException e) {
                file.delete();
                throw e;
            }
        }
        require(file.isFile() && file.length() > 0, "样本不可读 " + name);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 2 || request == 3) {
            if (result == RESULT_CANCELED) { report.setText("已取消"); return; }
            try {
                require(data != null && (data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0, "缺少读取授权");
                boolean persist = (data.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0;
                require(persist == (request == 3), "持久授权不符");
                android.content.ClipData clip = data.getClipData();
                int count = clip == null ? 1 : clip.getItemCount();
                require(count > 0 && (request == 3 || count == 1), "数量错误");
                for (int n = 0; n < count; n++) {
                    Uri uri = clip == null ? data.getData() : clip.getItemAt(n).getUri();
                    String type = getContentResolver().getType(uri);
                    require(type != null && (type.startsWith("image/") || (request == 3 && type.equals("application/pdf"))), "类型错误");
                    try (InputStream in = getContentResolver().openInputStream(uri)) { require(in != null && in.read() >= 0, "文件为空"); }
                }
                report.setText("✓ 类型、授权和读取通过，共 " + count + " 个文件");
            } catch (Exception e) { report.setText("文件测试失败 " + e); }
            return;
        }
        if (request != 1) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            report.setText("未返回目录。");
            return;
        }
        final Uri tree = data.getData();
        choose.setEnabled(false);
        report.setText("✓ 收到目录 URI\n");
        new Thread(new Runnable() {
            @Override public void run() {
                boolean passed = false;
                try {
                    runChecks(tree);
                    passed = true;
                } catch (Exception e) { line("失败 " + step + "  " + e); }
                finally {
                    Collections.reverse(created);
                    for (Uri u : created) {
                        try {
                            if (empty(u) && DocumentsContract.deleteDocument(getContentResolver(), u)) continue;
                        } catch (Exception ignored) {}
                        passed = false;
                        line("未清理 " + u.getLastPathSegment());
                    }
                    created.clear();
                    if (passed) line("✓ 清理完成，全部通过");
                    runOnUiThread(new Runnable() {
                        @Override public void run() { choose.setEnabled(true); }
                    });
                }
            }
        }, "SAF-test").start();
    }

    private void line(final String text) {
        runOnUiThread(new Runnable() {
            @Override public void run() { report.setText(report.getText().toString() + text + "\n"); }
        });
    }

    private static void require(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }

    // Never recursively remove a directory containing anything left by another writer.
    private boolean empty(Uri u) {
        if (!Document.MIME_TYPE_DIR.equals(getContentResolver().getType(u))) return false;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(u, DocumentsContract.getDocumentId(u));
        try (Cursor c = getContentResolver().query(children, new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            return c != null && c.getCount() == 0;
        }
    }

    private Uri make(Uri parent, String type, String name) throws IOException {
        step = "创建 " + name;
        Uri u = DocumentsContract.createDocument(getContentResolver(), parent, type, name);
        require(u != null, "没有返回 URI");
        if (type.equals(Document.MIME_TYPE_DIR)) created.add(u);
        return u;
    }

    private void runChecks(Uri tree) throws Exception {
        ContentResolver r = getContentResolver();
        step = "查询目录";
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor c = r.query(root, new String[]{Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE}, null, null, null)) {
            require(c != null && c.moveToFirst() && c.getString(0) != null && Document.MIME_TYPE_DIR.equals(c.getString(1)), "目录元数据缺失");
        }
        line("✓ 目录名称和类型");
        Uri dir = make(root, Document.MIME_TYPE_DIR, "Megler SAF-" + UUID.randomUUID().toString());
        Uri sub = make(dir, Document.MIME_TYPE_DIR, "SYSTEM");
        line("✓ 嵌套目录");
        for (String name : new String[]{".nomedia", "ppsspp.ini", "trigwars_main.mod", "中文 存档"}) {
            Uri file = make(sub, "application/octet-stream", name);
            try {
                Uri expected = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(sub) + "/" + name);
                require(expected.equals(file), "文件被改名 " + file.getLastPathSegment());
                step = "写入 " + name;
                try (OutputStream out = r.openOutputStream(file)) { out.write(42); }
                step = "读回 " + name;
                try (InputStream in = r.openInputStream(expected)) { require(in.read() == 42, "内容不一致"); }
                if ("ppsspp.ini".equals(name)) {
                    step = "移动文件";
                    Uri moved = DocumentsContract.moveDocument(r, file, sub, dir);
                    require(moved != null, "移动未返回 URI");
                    file = moved;
                    try (InputStream in = r.openInputStream(file)) { require(in.read() == 42, "移动后内容不一致"); }
                    line("✓ 移动并读回");
                }
            } finally {
                require(DocumentsContract.deleteDocument(r, file), "文件清理失败");
            }
            line("✓ " + name);
        }
    }
}
