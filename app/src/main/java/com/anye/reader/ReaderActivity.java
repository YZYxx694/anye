package com.anye.reader;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class ReaderActivity extends Activity {
    private static final String[] FONT_NAMES = {"原书字体", "衬线体", "无衬线体", "等宽体"};
    private static final String[] FONT_CSS = {"", "serif", "sans-serif", "monospace"};
    private static final int[] FONT_SIZES = {15, 17, 19, 21, 23, 26, 30};
    private static final String[] LINE_SPACING = {"1.35", "1.55", "1.75", "2.00", "2.25"};
    private static final String[] PAGE_MODES = {"连续滚动 · 横滑切章", "横向翻页 · 按屏推进"};
    private static final int PAPER = 0xfff5eddf, INK = 0xff292823, ACCENT = 0xff42665d;
    private final ExecutorService imports = Executors.newSingleThreadExecutor();
    private final ExecutorService previews = Executors.newSingleThreadExecutor();
    private final android.util.LruCache<String, Bitmap> thumbnails = new android.util.LruCache<>(28);
    private SharedPreferences prefs;
    private LinearLayout root, toolbar;
    private TurningPage page;
    private TextView position;
    private WebView web;
    private Epub epub;
    private PdfRenderer pdf;
    private File current;
    private int index;
    private float downX, downY;
    private int dragDirection;
    private boolean verticalGesture;
    private boolean dark, dragging, changingPage;
    private int shelfVersion;
    private String chapterFragment;
    private boolean scrollToEnd;
    private File directory;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("books", MODE_PRIVATE);
        dark = prefs.getBoolean("dark", false);
        directory = new File(getFilesDir(), "books");
        directory.mkdirs();
        shelf();
        if (state != null && state.getString("current") != null) {
            read(new File(directory, state.getString("current")));
        } else {
            accept(getIntent());
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        accept(intent);
    }

    private void accept(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null && "content".equals(uri.getScheme())) importBook(uri);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (current != null) state.putString("current", current.getName());
        savePosition();
        super.onSaveInstanceState(state);
    }

    private int dp(float n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private int paper() { return dark ? 0xff262521 : PAPER; }
    private int ink() { return dark ? 0xffeee3d0 : INK; }

    private void layout() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(paper());
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
        root.requestApplyInsets();
        getWindow().setStatusBarColor(paper());
        getWindow().setNavigationBarColor(paper());
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private TextView label(String text, int size) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(ink());
        return view;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private void button(LinearLayout row, String text, Runnable action) {
        boolean primary = text.equals("＋ 导入");
        boolean arrow = text.equals("‹") || text.equals("›");
        TextView button = label(text, arrow ? 25 : 14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(primary ? Color.WHITE : ink());
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setMinimumWidth(dp(48));
        int fill = primary ? ACCENT : dark ? 0xff37352f : 0xffeae1d1;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),
                rounded(fill, 22), null));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, dp(44));
        size.setMargins(dp(5), dp(6), dp(5), dp(6));
        row.addView(button, size);
        button.setFocusable(true);
        if (arrow) button.setContentDescription(text.equals("‹") ? "上一页" : "下一页");
        button.setOnClickListener(view -> action.run());
    }

    private void shelf() {
        closeBook();
        int generation = ++shelfVersion;
        layout();
        TextView heading = label("我的书库", 37);
        heading.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        heading.setLetterSpacing(.06f);
        heading.setPadding(dp(22), dp(18), dp(22), dp(8));
        root.addView(heading);
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(dp(12), 0, 0, 0);
        root.addView(actions);
        button(actions, "＋ 导入", this::pick);
        button(actions, "Z-Library", this::online);

        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        GridLayout grid = new GridLayout(this) {
            private final Paint shelfPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                for (int i = 0; i < getChildCount(); i += getColumnCount()) {
                    ViewGroup tile = (ViewGroup) getChildAt(i);
                    float top = tile.getTop() + tile.getChildAt(0).getBottom() - dp(2);
                    float left = dp(11);
                    float right = getWidth() - dp(11);
                    shelfPaint.setColor(dark ? 0xff493a2e : 0xffae8967);
                    canvas.drawRoundRect(left, top, right, top + dp(9), dp(3), dp(3), shelfPaint);
                    shelfPaint.setColor(dark ? 0xff352922 : 0xff99714f);
                    canvas.drawRoundRect(left, top + dp(5), right, top + dp(9), dp(2), dp(2), shelfPaint);
                }
            }
        };
        grid.setWillNotDraw(false);
        int columns = Math.max(2, (getResources().getConfiguration().screenWidthDp - 28) / 106);
        grid.setColumnCount(columns);
        grid.setPadding(dp(14), dp(12), dp(14), dp(16));
        File[] books = directory.listFiles(file -> file.getName().endsWith(".epub")
                || file.getName().endsWith(".pdf"));
        if (books == null || books.length == 0) {
            TextView empty = label("导入一本 EPUB 或 PDF，开始离线阅读。", 16);
            empty.setPadding(dp(9), dp(18), dp(9), dp(18));
            scroll.addView(empty);
            return;
        }
        scroll.addView(grid);
        Arrays.sort(books, Comparator.comparingLong(File::lastModified).reversed());
        int width = getResources().getConfiguration().screenWidthDp;
        int[] covers = {0xff315c56, 0xff854c3e, 0xff455579, 0xff755735};
        for (File book : books) {
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            int tileWidth = Math.max(80, (width - 28) / columns - 14);
            FrameLayout cover = new FrameLayout(this);
            cover.setBackground(rounded(covers[Math.floorMod(title(book).hashCode(), covers.length)], 9));
            cover.setClipToOutline(true);
            cover.setElevation(dp(3));
            tile.addView(cover, new LinearLayout.LayoutParams(-1, dp(tileWidth * 1.42f)));

            TextView fallback = label(title(book), 19);
            fallback.setTypeface(Typeface.SERIF);
            fallback.setTextColor(0xfffff7e8);
            fallback.setMaxLines(4);
            fallback.setEllipsize(android.text.TextUtils.TruncateAt.END);
            fallback.setGravity(Gravity.BOTTOM);
            fallback.setPadding(dp(14), dp(14), dp(14), dp(16));
            cover.addView(fallback, new FrameLayout.LayoutParams(-1, -1));

            ImageView artwork = new ImageView(this);
            artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
            cover.addView(artwork, new FrameLayout.LayoutParams(-1, -1));

            TextView caption = label(title(book), 15);
            caption.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            caption.setMaxLines(2);
            caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
            caption.setPadding(0, dp(14), 0, dp(10));
            caption.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout details = new LinearLayout(this);
            details.setGravity(Gravity.CENTER_VERTICAL);
            details.setPadding(0, dp(4), 0, 0);
            tile.addView(details, new LinearLayout.LayoutParams(-1, -2));
            details.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));

            TextView menuButton = label("⋯", 21);
            menuButton.setGravity(Gravity.CENTER);
            menuButton.setContentDescription(title(book) + "的选项");
            menuButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),
                    null, rounded(Color.WHITE, 20)));
            details.addView(menuButton, new LinearLayout.LayoutParams(dp(36), dp(48)));
            menuButton.setFocusable(true);
            menuButton.setOnClickListener(view -> {
                PopupMenu menu = new PopupMenu(this, view);
                menu.getMenu().add("从书库删除");
                menu.setOnMenuItemClickListener(item -> {
                    confirmDeletion(book);
                    return true;
                });
                menu.show();
            });

            GridLayout.LayoutParams card = new GridLayout.LayoutParams();
            card.width = dp(tileWidth);
            card.height = -2;
            card.setMargins(dp(7), dp(8), dp(7), dp(10));
            grid.addView(tile, card);
            tile.setOnClickListener(view -> read(book));
            tile.setOnLongClickListener(view -> {
                confirmDeletion(book);
                return true;
            });
            showPreview(book, artwork, fallback, generation);
        }
    }

    private void confirmDeletion(File book) {
        new AlertDialog.Builder(this)
                .setTitle("从书库删除？")
                .setMessage("《" + title(book) + "》在岸页中的副本和阅读进度将被删除。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    if (!book.delete()) {
                        toast("删除失败");
                        return;
                    }
                    String key = book.getName();
                    thumbnails.remove(key);
                    prefs.edit().remove("title/" + key).remove("page/" + key)
                            .remove("scroll/" + key).remove("font/" + key)
                            .remove("size/" + key).remove("spacing/" + key)
                            .remove("mode/" + key).apply();
                    shelf();
                }).show();
    }

    private void showPreview(File book, ImageView image, TextView fallback, int generation) {
        Bitmap cached = thumbnails.get(book.getName());
        if (cached != null) {
            image.setImageBitmap(cached);
            fallback.setVisibility(View.INVISIBLE);
            return;
        }
        previews.execute(() -> {
            Bitmap bitmap = preview(book);
            if (bitmap == null) return;
            thumbnails.put(book.getName(), bitmap);
            runOnUiThread(() -> {
                if (!isDestroyed() && current == null && shelfVersion == generation) {
                    image.setImageBitmap(bitmap);
                    fallback.setVisibility(View.INVISIBLE);
                }
            });
        });
    }

    private Bitmap preview(File book) {
        try {
            if (book.getName().endsWith(".pdf")) {
                try (PdfRenderer renderer = openPdf(book); PdfRenderer.Page first = renderer.openPage(0)) {
                    float scale = Math.min(360f / first.getWidth(), 510f / first.getHeight());
                    Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(first.getWidth() * scale)),
                            Math.max(1, Math.round(first.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(Color.WHITE);
                    first.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    return bitmap;
                }
            }
            try (Epub source = new Epub(book)) {
                if (source.coverPath == null) return null;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                try (InputStream stream = source.open(source.coverPath)) {
                    BitmapFactory.decodeStream(stream, null, options);
                }
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 720) {
                    options.inSampleSize *= 2;
                }
                options.inJustDecodeBounds = false;
                try (InputStream stream = source.open(source.coverPath)) {
                    return BitmapFactory.decodeStream(stream, null, options);
                }
            }
        } catch (Exception error) {
            return null;
        }
    }

    private String title(File file) {
        String name = prefs.getString("title/" + file.getName(), file.getName());
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private void pick() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(picker, 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 1 || result != RESULT_OK || data == null) return;
        Set<Uri> selected = new LinkedHashSet<>();
        ClipData files = data.getClipData();
        if (files != null) {
            for (int i = 0; i < files.getItemCount(); i++) {
                Uri uri = files.getItemAt(i).getUri();
                if (uri != null) selected.add(uri);
            }
        }
        if (data.getData() != null) selected.add(data.getData());
        if (!selected.isEmpty()) importBooks(selected);
    }

    private void online() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://");
        input.setText(prefs.getString("online", ""));
        new AlertDialog.Builder(this).setTitle("Z-Library 下载")
                .setMessage("填入你使用的 Z-Library HTTPS 地址。下载有权获取的书籍后，可分享给「岸页」，或从系统下载目录导入。")
                .setView(input).setNegativeButton("取消", null)
                .setNeutralButton("导入已下载书籍", (dialog, which) -> pick())
                .setPositiveButton("打开网站", (dialog, which) -> {
                    Uri url = Uri.parse(input.getText().toString().trim());
                    if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null
                            || url.getHost().isEmpty()) {
                        toast("请输入完整的 HTTPS 地址");
                        return;
                    }
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE));
                        prefs.edit().putString("online", url.toString()).apply();
                    } catch (ActivityNotFoundException error) {
                        toast("找不到可打开网站的浏览器");
                    }
                }).show();
    }

    private void importBook(Uri uri) {
        importBooks(Collections.singleton(uri));
    }

    private void importBooks(Collection<Uri> selected) {
        toast("正在导入 " + selected.size() + " 本书…");
        imports.execute(() -> {
            int completed = 0;
            for (Uri uri : selected) {
                try {
                    copyBook(uri);
                    completed++;
                } catch (Exception error) {
                    android.util.Log.w("Anye", "Book import failed", error);
                }
            }
            int success = completed;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (success > 0 && current == null) shelf();
                int failed = selected.size() - success;
                toast("已导入 " + success + " 本" + (failed == 0 ? "" :
                        "，" + failed + " 本失败。请检查格式、大小和读取权限。"));
            });
        });
    }

    private void copyBook(Uri uri) throws Exception {
        File temporary = null;
        try {
            String name = null;
            try (Cursor cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
            }
            if (name == null) name = "未命名";
            String lower = name.toLowerCase(Locale.ROOT);
            String mime = getContentResolver().getType(uri);
            String extension;
            if (lower.endsWith(".pdf") || "application/pdf".equals(mime)) extension = ".pdf";
            else if (lower.endsWith(".epub") || "application/epub+zip".equals(mime)) extension = ".epub";
            else throw new IOException("请选择 EPUB 或 PDF 文件");
            if (!lower.endsWith(extension)) name += extension;
            temporary = File.createTempFile("import-", ".tmp", directory);
            try (InputStream in = getContentResolver().openInputStream(uri);
                    OutputStream out = new FileOutputStream(temporary)) {
                if (in == null) throw new IOException("无法读取文件");
                byte[] buffer = new byte[65536];
                long total = 0;
                for (int size; (size = in.read(buffer)) != -1;) {
                    total += size;
                    if (total > 250_000_000) throw new IOException("文件超过 250 MB");
                    out.write(buffer, 0, size);
                }
            }
            if (extension.equals(".epub")) {
                try (Epub book = new Epub(temporary)) {
                    if (book.chapters.isEmpty()) throw new IOException("没有可阅读章节");
                }
            } else {
                try (PdfRenderer book = openPdf(temporary)) {
                    if (book.getPageCount() == 0) throw new IOException("没有可阅读页面");
                }
            }
            File destination = new File(directory, UUID.randomUUID() + extension);
            if (!temporary.renameTo(destination)) throw new IOException("保存文件失败");
            prefs.edit().putString("title/" + destination.getName(), name).apply();
        } finally {
            if (temporary != null) temporary.delete();
        }
    }

    private PdfRenderer openPdf(File file) throws IOException {
        ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            return new PdfRenderer(descriptor);
        } catch (IOException | RuntimeException error) {
            descriptor.close();
            throw error;
        }
    }

    private void read(File file) {
        closeBook();
        try {
            if (file.getName().endsWith(".pdf")) pdf = openPdf(file);
            else epub = new Epub(file);
            current = file;
            index = Math.max(0, Math.min(count() - 1, prefs.getInt("page/" + file.getName(), 0)));
            layout();
            toolbar = new LinearLayout(this);
            toolbar.setGravity(Gravity.CENTER_VERTICAL);
            toolbar.setPadding(dp(11), dp(4), dp(11), 0);
            root.addView(toolbar);
            button(toolbar, "书库", this::shelf);
            TextView title = label(title(file), 16);
            title.setGravity(Gravity.CENTER);
            title.setTypeface(Typeface.SERIF);
            title.setSingleLine();
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            if (epub != null) button(toolbar, "阅读设置", this::readingSettings);
            button(toolbar, dark ? "日间" : "夜间", () -> {
                dark = !dark;
                prefs.edit().putBoolean("dark", dark).apply();
                read(file);
            });
            page = new TurningPage(this, paper());
            root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout navigation = new LinearLayout(this);
            navigation.setGravity(Gravity.CENTER);
            navigation.setPadding(0, 0, 0, dp(5));
            root.addView(navigation);
            button(navigation, "‹", () -> advance(-1));
            position = label("", 14);
            position.setGravity(Gravity.CENTER);
            position.setMinWidth(dp(110));
            navigation.addView(position);
            position.setOnClickListener(view -> {
                if (epub != null) showContents();
                else jump();
            });
            if (epub != null) button(navigation, "目录", this::showContents);
            button(navigation, "›", () -> advance(1));
            render(prefs.getInt("scroll/" + file.getName(), 0));
        } catch (Exception error) {
            shelf();
            toast("无法打开这本书");
        }
    }

    private int bookOption(String name, int fallback, int length) {
        int selected = prefs.getInt(name + "/" + current.getName(), fallback);
        return selected >= 0 && selected < length ? selected : fallback;
    }

    private boolean paged() {
        return epub != null && bookOption("mode", 0, PAGE_MODES.length) == 1;
    }

    private void readingSettings() {
        File book = current;
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(22), dp(8), dp(22), dp(8));
        String[] sizes = new String[FONT_SIZES.length];
        for (int i = 0; i < sizes.length; i++) sizes[i] = FONT_SIZES[i] + " sp";
        Spinner font = setting(fields, "字体", FONT_NAMES, bookOption("font", 0, FONT_NAMES.length));
        Spinner size = setting(fields, "字号", sizes, bookOption("size", 2, sizes.length));
        Spinner spacing = setting(fields, "行距", LINE_SPACING, bookOption("spacing", 2, LINE_SPACING.length));
        Spinner mode = setting(fields, "翻页模式", PAGE_MODES, bookOption("mode", 0, PAGE_MODES.length));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        new AlertDialog.Builder(this).setTitle("阅读设置").setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", (dialog, which) -> {
                    if (current != book || changingPage) return;
                    int offset = web == null ? 0 : web.getScrollY();
                    String key = "/" + book.getName();
                    prefs.edit().putInt("font" + key, font.getSelectedItemPosition())
                            .putInt("size" + key, size.getSelectedItemPosition())
                            .putInt("spacing" + key, spacing.getSelectedItemPosition())
                            .putInt("mode" + key, mode.getSelectedItemPosition()).apply();
                    render(offset);
                }).show();
    }

    private Spinner setting(LinearLayout fields, String name, String[] options, int selected) {
        TextView heading = new TextView(this);
        heading.setText(name);
        heading.setPadding(0, dp(10), 0, 0);
        fields.addView(heading);
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        spinner.setContentDescription(name);
        spinner.setMinimumHeight(dp(48));
        fields.addView(spinner, new LinearLayout.LayoutParams(-1, -2));
        return spinner;
    }

    private void showContents() {
        if (changingPage) return;
        List<Epub.TocEntry> contents = epub.contents;
        String[] labels = new String[contents.size()];
        for (int i = 0; i < contents.size(); i++) labels[i] = contents.get(i).title;
        new AlertDialog.Builder(this).setTitle("目录").setItems(labels, (dialog, which) -> {
            Epub.TocEntry entry = contents.get(which);
            index = entry.chapter;
            chapterFragment = entry.fragment;
            render(0);
            savePosition();
        }).setNegativeButton("关闭", null).show();
    }

    private void advance(int delta) {
        if (changingPage) return;
        int offset = paged() && web != null ? web.getScrollY() : 0;
        if (paged() && web != null) {
            int max = maxScroll(web);
            int next = Math.max(0, Math.min(max, offset + delta * Math.max(1, web.getHeight() - dp(22))));
            if (Math.abs(next - offset) > dp(2)) {
                finishTurn(delta, () -> {
                    web.scrollTo(0, next);
                    savePosition();
                });
                return;
            }
            scrollToEnd = delta < 0 && index > 0;
        }
        turn(delta);
    }

    private int maxScroll(WebView view) {
        return Math.max(0, Math.round(view.getContentHeight() * view.getScale()) - view.getHeight());
    }

    private int count() { return pdf != null ? pdf.getPageCount() : epub.chapters.size(); }

    private void jump() {
        EditText entry = new EditText(this);
        entry.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        entry.setHint("1–" + count());
        new AlertDialog.Builder(this).setTitle(pdf != null ? "跳到页面" : "跳到章节")
                .setView(entry).setNegativeButton("取消", null)
                .setPositiveButton("前往", (dialog, which) -> {
                    try {
                        int target = Integer.parseInt(entry.getText().toString()) - 1;
                        if (target >= 0 && target < count()) turn(target - index);
                        else toast("超出范围");
                    } catch (NumberFormatException error) {
                        toast("请输入有效数字");
                    }
                }).show();
    }

    private void turn(int delta) {
        int next = index + delta;
        if (changingPage) return;
        if (delta == 0 || next < 0 || next >= count()) {
            page.finish(false, () -> {});
            return;
        }
        finishTurn(Integer.signum(delta), () -> {
            index = next;
            render(0);
            savePosition();
        });
    }

    private void finishTurn(int direction, Runnable showDestination) {
        changingPage = true;
        TurningPage active = page;
        if (!dragging) active.pull(direction, .035f);
        active.finish(true, () -> {
            if (page == active && current != null) showDestination.run();
            changingPage = false;
        });
    }

    private void render(int scroll) {
        removePage();
        position.setText((index + 1) + " / " + count() + (pdf != null ? " 页" : " 章"));
        if (pdf != null) {
            try (PdfRenderer.Page source = pdf.openPage(index)) {
                float scale = Math.min(1600f / source.getWidth(), 2000f / source.getHeight());
                Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(source.getWidth() * scale)),
                        Math.max(1, Math.round(source.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                source.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                ImageView image = new ImageView(this);
                image.setImageBitmap(bitmap);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setOnTouchListener((view, event) -> swipe(event, true));
                page.addView(image, new FrameLayout.LayoutParams(-1, -1));
            } catch (RuntimeException error) {
                page.addView(label("这一页无法显示。", 16));
            }
        } else {
            renderEpub(scroll);
        }
    }

    private void renderEpub(int scroll) {
        Epub book = epub;
        String family = FONT_CSS[bookOption("font", 0, FONT_CSS.length)];
        String lineHeight = LINE_SPACING[bookOption("spacing", 2, LINE_SPACING.length)];
        int fontSize = FONT_SIZES[bookOption("size", 2, FONT_SIZES.length)];
        String fragment = chapterFragment;
        chapterFragment = null;
        boolean atEnd = scrollToEnd;
        scrollToEnd = false;
        String chapter = book.chapters.get(index);
        web = new WebView(this);
        web.setBackgroundColor(paper());
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setDefaultFontSize(fontSize);
        web.setLongClickable(false);
        web.setOnLongClickListener(view -> true);
        web.setOnTouchListener((view, event) -> swipe(event, false));
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request.isForMainFrame() && "book.invalid".equals(request.getUrl().getHost())) {
                    String path = request.getUrl().getPath();
                    int target = path == null || path.isEmpty() ? -1 : book.chapters.indexOf(path.substring(1));
                    if (target == index && request.getUrl().getFragment() != null) return false;
                    if (target >= 0 && !changingPage) {
                        index = target;
                        chapterFragment = request.getUrl().getFragment();
                        render(0);
                        savePosition();
                    }
                }
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                String path = url.getPath();
                if ("https".equals(url.getScheme()) && "book.invalid".equals(url.getHost())
                        && path != null && path.length() > 1) {
                    try {
                        InputStream input = book.open(path.substring(1));
                        if (input != null) {
                            if (request.isForMainFrame()) {
                                try (InputStream source = input) {
                                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                                    byte[] buffer = new byte[8192];
                                    for (int size; (size = source.read(buffer)) != -1;) {
                                        if (bytes.size() + size > 24_000_000) return response("text/plain", "章节过大");
                                        bytes.write(buffer, 0, size);
                                    }
                                    String html = bytes.toString("UTF-8");
                                    String css = "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                                            + "<meta http-equiv='Content-Security-Policy' content=\"default-src 'self'; script-src 'none'; object-src 'none'; frame-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'\">"
                                            + "<style>html,body{background:" + color(paper()) + "!important;color:"
                                            + color(ink()) + "!important}body{margin:7vw!important;"
                                            + "overflow-wrap:break-word}img,svg{max-width:100%;height:auto}"
                                            + "html,body,body *{-webkit-user-select:none!important;user-select:none!important;"
                                            + "-webkit-touch-callout:none!important}"
                                            + "html body,html body :is(p,li,dt,dd,blockquote,div){line-height:"
                                            + lineHeight + "!important}"
                                            + "html body{font-size:" + fontSize + "px!important}"
                                            + (family.isEmpty() ? "" :
                                                    "html body,html body *{font-family:" + family + "!important}")
                                            + "</style>";
                                    java.util.regex.Matcher head = java.util.regex.Pattern
                                            .compile("<head(?:\\s[^>]*)?>", java.util.regex.Pattern.CASE_INSENSITIVE)
                                            .matcher(html);
                                    html = head.find() ? html.substring(0, head.end()) + css
                                            + html.substring(head.end()) : css + html;
                                    return response("text/html", html);
                                }
                            }
                            String type = java.net.URLConnection.guessContentTypeFromName(path);
                            if (path.endsWith(".css")) type = "text/css";
                            return new WebResourceResponse(type == null ? "application/octet-stream" : type,
                                    null, input);
                        }
                    } catch (IOException ignored) {
                        // The archive may have been closed while a request was in flight.
                    }
                }
                return response("text/plain", "");
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (view == web && (scroll > 0 || atEnd)) {
                    view.postVisualStateCallback(0, new WebView.VisualStateCallback() {
                        @Override public void onComplete(long requestId) {
                            if (view == web) view.scrollTo(0, atEnd ? maxScroll(view) : scroll);
                        }
                    });
                }
            }
        });
        page.addView(web, new FrameLayout.LayoutParams(-1, -1));
        Uri address = new Uri.Builder().scheme("https").authority("book.invalid")
                .path("/" + chapter).fragment(fragment).build();
        web.loadUrl(address.toString());
    }

    private static WebResourceResponse response(String mime, String body) {
        return new WebResourceResponse(mime, "UTF-8", new ByteArrayInputStream(
                body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static String color(int color) {
        return String.format(Locale.ROOT, "#%06x", color & 0xffffff);
    }

    private boolean swipe(MotionEvent event, boolean consume) {
        if (changingPage) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                page.clearFold();
                downX = event.getRawX();
                downY = event.getRawY();
                dragging = false;
                verticalGesture = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float x = event.getRawX() - downX;
                float y = event.getRawY() - downY;
                if (!dragging && !verticalGesture && Math.max(Math.abs(x), Math.abs(y)) > dp(12)) {
                    verticalGesture = Math.abs(y) >= Math.abs(x);
                    if (!verticalGesture) {
                        dragging = true;
                        dragDirection = x < 0 ? 1 : -1;
                        if (web != null) {
                            MotionEvent cancel = MotionEvent.obtain(event);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            web.onTouchEvent(cancel);
                            cancel.recycle();
                        }
                    }
                }
                if (dragging) {
                    float distance = Math.max(0, -x * dragDirection);
                    page.pull(dragDirection, Math.min(.82f, distance / Math.max(1, page.getWidth())));
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) break;
                float distance = (downX - event.getRawX()) * dragDirection;
                if (event.getActionMasked() == MotionEvent.ACTION_UP
                        && distance > Math.min(dp(78), page.getWidth() * .18f)) {
                    advance(dragDirection);
                } else {
                    page.finish(false, () -> {});
                }
                dragging = false;
                return true;
            default:
                break;
        }
        return consume;
    }

    private void savePosition() {
        if (current == null) return;
        prefs.edit().putInt("page/" + current.getName(), index)
                .putInt("scroll/" + current.getName(), web == null ? 0 : web.getScrollY()).apply();
    }

    private void removePage() {
        if (page != null) page.removeAllViews();
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
    }

    private void closeBook() {
        if (current == null && epub == null && pdf == null) return;
        savePosition();
        if (page != null) page.clearFold();
        changingPage = false;
        scrollToEnd = false;
        chapterFragment = null;
        removePage();
        try {
            if (epub != null) epub.close();
        } catch (IOException ignored) {
            // No reader state depends on the closed archive.
        }
        if (pdf != null) pdf.close();
        current = null;
        pdf = null;
        epub = null;
        page = null;
    }

    @Override protected void onPause() {
        savePosition();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (current != null) shelf();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        closeBook();
        imports.shutdown();
        previews.shutdownNow();
        super.onDestroy();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
