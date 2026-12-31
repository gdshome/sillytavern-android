package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.Painter;
import app.taproom.core.Prompts;

public class ChatActivity extends Activity implements Session.Screen {
    private Session session;
    private final Rows adapter = new Rows();
    private final Set<Integer> openThoughts = new HashSet<Integer>();
    private ListView list;
    private EditText input;
    private ImageButton send;
    private ImageView face;
    private TextView title, model, problem;
    private View problemBox;
    private ProgressBar progress;
    /** Whether the list keeps showing the end while a reply grows. Dragging the list turns it off. */
    private boolean follow = true;
    private boolean opened, visible;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build();
        Intent i = getIntent();
        String file = state != null ? state.getString("file", "") : i.getStringExtra("file");
        attach(i.getStringExtra("avatar"), i.getStringExtra("name"), file == null ? "" : file, state == null && i.getBooleanExtra("new", false));
        if (state == null && i.getStringExtra("note") != null) session.bring(i.getStringExtra("note"));
        input.setText(App.notes().getString("draft:" + session.avatar, ""));
        input.setSelection(input.length());
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putString("file", session.file); }

    @Override protected void onStart() { super.onStart(); visible = true; session.screen = this; changed(); session.catchUp(); session.refresh(); }

    @Override protected void onStop() {
        super.onStop();
        visible = false;
        if (viewer != null) viewer.left(this);
        if (session.screen == this) session.screen = null;
        App.notes().edit().putString("draft:" + session.avatar, input.getText().toString()).apply();
    }

    private void attach(String avatar, String name, String file, boolean startNew) {
        if (session != null && session.screen == this) session.screen = null;
        Session s = null;
        if (!startNew) for (Session o : App.SESSIONS.values()) {
            // A chat that is still being written is picked up again instead of loaded a second time.
            if (o.avatar.equals(avatar) && (o.file.equals(Chat.plainName(file)) || file.isEmpty() && o.busy)) s = o;
        }
        if (s == null) {
            s = new Session(avatar, name, Chat.plainName(file));
            for (String k : new ArrayList<String>(App.SESSIONS.keySet())) if (!App.SESSIONS.get(k).busy) App.SESSIONS.remove(k);
            App.SESSIONS.put(avatar + "/" + System.nanoTime(), s);
        }
        session = s;
        session.screen = this;
        openThoughts.clear();
        follow = true;
        opened = false;
        problemBox.setVisibility(View.GONE);
        undoBox.setVisibility(View.GONE);
        title.setText(name);
        News.seen(avatar);
        title.setContentDescription(name + ". Open their page.");
        if (finding != null) endFind();
        backdrop();
        if (!s.loaded && !s.busy) s.open(startNew);
        changed();
        if (visible) s.catchUp();
    }

    /** Counts background changes, so that a picture that loads slowly can't replace a newer choice. */
    private int backdrops;
    private String behind = "", faceVersion = "";

    private final Runnable restyle = new Runnable() {
        // A new adapter call makes the list build its rows again with the new size and colours.
        @Override public void run() { list.setAdapter(adapter); backdrop(); toEnd(); quick(); }
    };

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == Appearance.PHOTO && result == RESULT_OK) Appearance.chosen(this, data, restyle); else super.onActivityResult(code, result, data);
    }

    /** Puts the character's picture behind the whole window, so that the keyboard doesn't squeeze it. */
    private void backdrop() {
        final Session s = session;
        getWindow().setBackgroundDrawable(new Cover(null));
        final int turn = ++backdrops;
        behind = s.background;
        faceVersion = Images.version(s.avatar);
        Images.show(face, Images.SMALL, s.avatar);
        if (Appearance.plain()) return;
        final Images.Done show = new Images.Done() {
            @Override public void got(Bitmap b) { if (turn == backdrops && !isDestroyed()) getWindow().setBackgroundDrawable(new Cover(b)); }
        };
        // A background that belongs to this chat comes before the one for all chats.
        if (!behind.isEmpty()) Images.load(Images.CHAT, behind, show);
        else if (!Appearance.own()) Images.load(Images.FULL, s.avatar, show);
        else App.IO.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                try { b = BitmapFactory.decodeFile(Appearance.photo().getPath()); } catch (OutOfMemoryError ignored) { }
                final Bitmap got = b;
                if (got != null) App.MAIN.post(new Runnable() { @Override public void run() { show.got(got); } });
            }
        });
    }

    private void build() {
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        LinearLayout page = Ui.column(this);
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        top.addView(back);
        View.OnClickListener person = new View.OnClickListener() { @Override public void onClick(View v) { person(); } };
        face = new ImageView(this);
        face.setScaleType(ImageView.ScaleType.CENTER_CROP);
        face.setBackground(Ui.round(this, Ui.RAISED, 20));
        face.setClipToOutline(true);
        // The name beside it does the same and is read aloud.
        face.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        face.setOnClickListener(person);
        LinearLayout.LayoutParams fp = Ui.size(Ui.dp(this, 40), Ui.dp(this, 40));
        fp.gravity = Gravity.CENTER_VERTICAL;
        fp.rightMargin = Ui.dp(this, 6);
        top.addView(face, fp);
        LinearLayout words = Ui.column(this);
        title = Ui.title(this, "", 18);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        model = Ui.text(this, "", 12, Ui.ACTION);
        model.setSingleLine(true);
        model.setCompoundDrawablePadding(Ui.dp(this, 3));
        model.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        words.addView(title);
        words.addView(model);
        // The name opens the character's page, the line below it the model.
        title.setBackground(Ui.press(this, null, 8));
        title.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        title.setMinHeight(Ui.dp(this, 30));
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setOnClickListener(person);
        model.setBackground(Ui.press(this, null, 8));
        model.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        model.setMinHeight(Ui.dp(this, 24));
        model.setGravity(Gravity.CENTER_VERTICAL);
        model.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setup(); } });
        top.addView(words, Ui.grow(Ui.WRAP));
        final ImageButton more = Ui.icon(this, R.drawable.ic_more, "Chat options", Ui.TEXT);
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { menu(more); } });
        top.addView(more);
        page.addView(top);

        LinearLayout find = Ui.row(this);
        find.setPadding(Ui.dp(this, 12), 0, 0, Ui.dp(this, 4));
        findText = Ui.field(this, "Search this chat", InputType.TYPE_CLASS_TEXT);
        findText.setSingleLine(true);
        findText.setBackground(Ui.round(this, 0xE62E2A3B, 24));
        findText.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findText.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) { if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) step(-1); return true; }
        });
        findText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence t, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) { if (finding != null) { finding = e.toString().trim(); search(); } }
        });
        find.addView(findText, Ui.grow(Ui.WRAP));
        findCount = Ui.text(this, "", 14, Ui.TEXT);
        findCount.setPadding(Ui.dp(this, 10), 0, 0, 0);
        findCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        find.addView(findCount);
        ImageButton up = Ui.icon(this, R.drawable.ic_up, "Earlier match", Ui.TEXT), down = Ui.icon(this, R.drawable.ic_down, "Later match", Ui.TEXT), shut = Ui.icon(this, R.drawable.ic_close, "Close search", Ui.TEXT);
        up.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step(-1); } });
        down.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step(1); } });
        shut.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { endFind(); } });
        find.addView(up);
        find.addView(down);
        find.addView(shut);
        find.setVisibility(View.GONE);
        findBar = find;
        page.addView(find);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        View foot = new View(this);
        foot.setLayoutParams(new AbsListView.LayoutParams(Ui.FILL, Ui.dp(this, 12)));
        list.addFooterView(foot, null, false);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScroll(AbsListView v, int first, int visible, int total) { jump(); }

            @Override public void onScrollStateChanged(AbsListView v, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) follow = false;
                if (state == SCROLL_STATE_IDLE) follow = atEnd();
                jump();
            }
        });
        list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { if (b - t != ob - ot) toEnd(); }
        });
        body.addView(list, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        progress = new ProgressBar(this);
        body.addView(progress, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        LinearLayout latest = Ui.row(this);
        latest.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        latest.setMinimumHeight(Ui.dp(this, 48));
        latest.setMinimumWidth(Ui.dp(this, 48));
        latest.setBackground(Ui.press(this, Ui.round(this, 0xF22E2A3B, 24), 24));
        arrived = Ui.text(this, "New message", 14, Ui.TEXT);
        arrived.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 8), 0);
        latest.addView(arrived);
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_down);
        latest.addView(arrow);
        latest.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { follow = true; toEnd(); jump(); } });
        FrameLayout.LayoutParams jp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM | Gravity.END);
        jp.setMargins(0, 0, Ui.dp(this, 12), Ui.dp(this, 10));
        jumper = latest;
        jumper.setVisibility(View.GONE);
        body.addView(jumper, jp);
        page.addView(body, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));

        LinearLayout undo = Ui.row(this);
        undo.setBackgroundColor(0xF2211E2A);
        undo.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        undoText = Ui.text(this, "", 14, Ui.TEXT);
        undoText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        undo.addView(undoText, Ui.grow(Ui.WRAP));
        TextView restore = Ui.button(this, "Undo", false);
        restore.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (session.busy) return; undoBox.setVisibility(View.GONE); session.undo(); } });
        undo.addView(restore);
        undoBox = undo;
        undo.setVisibility(View.GONE);
        page.addView(undo);

        LinearLayout box = Ui.row(this);
        box.setBackgroundColor(0xF2211E2A);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        problem = Ui.text(this, "", 14, Ui.ERROR);
        problem.setMaxLines(6);
        problem.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(problem, Ui.grow(Ui.WRAP));
        TextView again = Ui.button(this, "Try again", false);
        again.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { problemBox.setVisibility(View.GONE); again(); } });
        box.addView(again);
        problemBox = box;
        box.setVisibility(View.GONE);
        page.addView(box);

        LinearLayout row = Ui.row(this);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), 0);
        goOn = chip(row, "Continue", new Runnable() { @Override public void run() { follow = true; session.generate(Prompts.CONTINUE); } });
        other = chip(row, "New version", new Runnable() { @Override public void run() { follow = true; session.retry(); } });
        chip(row, "Write for me", new Runnable() { @Override public void run() { writeForMe(); } });
        chip(row, "Make a picture", new Runnable() { @Override public void run() { pictures(); } });
        chips = row;
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.addView(row);
        quick = strip;
        page.addView(strip);

        LinearLayout bar = Ui.row(this);
        bar.setGravity(Gravity.BOTTOM);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 10));
        input = Ui.field(this, "Message", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        input.setMaxLines(6);
        input.setBackground(Ui.round(this, 0xD92E2A3B, 24));
        bar.addView(input, Ui.grow(Ui.WRAP));
        send = Ui.icon(this, R.drawable.ic_send, "Send", Ui.TEXT);
        send.setBackground(Ui.press(this, Ui.round(this, Ui.FILLED, 24), 24));
        LinearLayout.LayoutParams sp = Ui.size(Ui.dp(this, 48), Ui.dp(this, 48));
        sp.leftMargin = Ui.dp(this, 8);
        send.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sendOrStop(); } });
        bar.addView(send, sp);
        page.addView(bar);
        setContentView(page);
    }

    // ---- Quick buttons and the way back to the end ----

    private LinearLayout chips;
    private View quick, jumper;
    private TextView goOn, other, arrived;
    /** How many messages the person has seen by being at the end. */
    private int seen;

    private TextView chip(LinearLayout to, String label, final Runnable does) {
        TextView t = Ui.text(this, label, 15, Ui.TEXT);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 48));
        // The button looks slimmer than the area that takes the tap.
        t.setBackground(new InsetDrawable(Ui.press(this, Ui.round(this, 0xE62E2A3B, 21), 21), 0, Ui.dp(this, 3), 0, Ui.dp(this, 3)));
        // This must come after the background, because an inset background replaces the padding with its own.
        t.setPadding(Ui.dp(this, 18), Ui.dp(this, 11), Ui.dp(this, 18), Ui.dp(this, 11));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (session.busy || !session.loaded) return;
                problemBox.setVisibility(View.GONE);
                does.run();
            }
        });
        LinearLayout.LayoutParams p = Ui.size(Ui.WRAP, Ui.WRAP);
        p.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        to.addView(t, p);
        return t;
    }

    /** The buttons stay in place while something is being written, so that the chat doesn't jump. */
    private void quick() {
        quick.setVisibility(Appearance.quick() && finding == null ? View.VISIBLE : View.GONE);
        boolean on = session.loaded && !session.busy;
        chips.setAlpha(on ? 1 : 0.45f);
        for (int i = 0; i < chips.getChildCount(); i++) chips.getChildAt(i).setEnabled(on);
        // While something is written the last message is in motion, so the buttons keep what they last offered.
        if (!on) return;
        Session.Row r = session.rows.isEmpty() ? null : session.rows.get(session.rows.size() - 1);
        boolean plain = r != null && !r.hidden && r.pictures.isEmpty() && !r.video;
        goOn.setVisibility(plain && !r.mine ? View.VISIBLE : View.GONE);
        boolean answer = session.waiting();
        other.setText(answer ? "Get a reply" : "New version");
        other.setVisibility(answer || plain && session.rows.size() > 1 ? View.VISIBLE : View.GONE);
    }

    private void writeForMe() {
        // What the model writes goes into the message box, so nothing of the person's may be in it.
        if (input.length() > 0) { Toast.makeText(this, "Send or clear your message first. This writes into the same box.", Toast.LENGTH_LONG).show(); return; }
        follow = true;
        session.generate(Prompts.IMPERSONATE);
        askToNotify();
    }

    private boolean atEnd() { return list.getLastVisiblePosition() >= list.getCount() - 1; }

    private boolean jumping;

    /** Waits for a moment, because the list also reports scrolling while it is being laid out. */
    private void jump() {
        if (session == null || jumper == null || jumping) return;
        jumping = true;
        list.post(new Runnable() { @Override public void run() { jumping = false; showJump(); } });
    }

    private void showJump() {
        int n = session.rows.size();
        boolean away = n > 0 && !follow && !atEnd();
        if (!away) seen = n;
        if (seen > n) seen = n;
        arrived.setVisibility(n > seen && !session.rows.get(n - 1).mine ? View.VISIBLE : View.GONE);
        jumper.setContentDescription(arrived.getVisibility() == View.VISIBLE ? "New message. Go to the latest." : "Go to the latest message");
        jumper.setVisibility(away ? View.VISIBLE : View.GONE);
    }

    // ---- Search in the chat ----

    /** The searched words, or null while the search is closed. */
    private String finding;
    private final List<Integer> hits = new ArrayList<Integer>();
    private int hit = -1;
    private View findBar;
    private EditText findText;
    private TextView findCount;

    private void startFind() {
        finding = "";
        findText.setText("");
        findBar.setVisibility(View.VISIBLE);
        findText.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(findText, 0);
        search();
        quick();
    }

    private void endFind() {
        finding = null;
        hits.clear();
        hit = -1;
        Ui.hideKeyboard(this);
        findBar.setVisibility(View.GONE);
        quick();
        adapter.notifyDataSetChanged();
    }

    /** Finds the messages with these words and goes to the latest one. */
    private void search() {
        collect();
        hit = hits.size() - 1;
        reach();
    }

    private void collect() {
        hits.clear();
        String q = finding.toLowerCase(Locale.getDefault());
        if (!q.isEmpty()) for (int i = 0; i < session.rows.size(); i++) if (session.rows.get(i).shown.toLowerCase(Locale.getDefault()).contains(q)) hits.add(i);
    }

    private void step(int by) {
        if (hits.isEmpty()) return;
        hit = (hit + by + hits.size()) % hits.size();
        reach();
    }

    private void reach() {
        findCount.setText(finding.isEmpty() ? "" : hits.isEmpty() ? "None" : (hit + 1) + "/" + hits.size());
        adapter.notifyDataSetChanged();
        if (hit < 0) return;
        follow = false;
        final int row = hits.get(hit);
        list.setSelectionFromTop(row, Ui.dp(this, 8));
        // In a long message the words can be far below its start.
        list.post(new Runnable() {
            @Override public void run() {
                View v = list.getChildAt(row - list.getFirstVisiblePosition());
                if (finding == null || v == null || !(v.getTag() instanceof Holder)) return;
                Holder h = (Holder) v.getTag();
                if (h.found < 0 || h.text.getLayout() == null || h.found > h.text.length()) return;
                int down = h.text.getLayout().getLineTop(h.text.getLayout().getLineForOffset(h.found));
                if (down > list.getHeight() / 2) list.setSelectionFromTop(row, list.getHeight() / 3 - down);
            }
        });
    }

    @Override public void onBackPressed() { if (finding != null) endFind(); else super.onBackPressed(); }

    /** Asks once for leave to show a notification when a reply finishes in the background. */
    private void askToNotify() {
        String p = "android.permission.POST_NOTIFICATIONS";
        if (!Notices.allowed(session.avatar) || Build.VERSION.SDK_INT < 33 || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED || App.notes().getBoolean("askedToNotify", false)) return;
        App.notes().edit().putBoolean("askedToNotify", true).apply();
        requestPermissions(new String[]{p}, 1);
    }

    /** Goes back to the character's page. A page below this chat is replaced, so that it is up to date and Back leads to the list. */
    private void person() {
        startActivity(new Intent(this, CharacterActivity.class).putExtra("avatar", session.avatar).putExtra("name", session.name).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    private void setup() {
        Switcher.open(this, session.locked, new Runnable() { @Override public void run() { session.refresh(); } });
    }

    private void sendOrStop() {
        if (session.busy) { if (!session.writing.isEmpty()) session.stop(); return; }
        if (!session.loaded) { if (!session.rows.isEmpty()) Toast.makeText(this, "This is a saved copy. Tap Try again to connect, then send.", Toast.LENGTH_LONG).show(); return; }
        problemBox.setVisibility(View.GONE);
        String text = input.getText().toString().trim();
        follow = true;
        if (text.isEmpty()) {
            if (session.waiting()) session.retry(); else Toast.makeText(this, "Write a message first.", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean picture = Painter.Command.read(text) != null;
        // SillyTavern treats every message that starts with a slash as a command too, and its commands live in its web page.
        if (!picture && text.matches("(?s)/[A-Za-z?#:][A-Za-z0-9_-]*(\\s.*)?")) {
            Toast.makeText(this, "Taproom only knows the /sd command. Use SillyTavern's web page for the others.", Toast.LENGTH_LONG).show();
            return;
        }
        input.setText("");
        if (finding != null) endFind();
        if (picture) session.paint(text); else session.send(text);
        askToNotify();
    }

    private void again() {
        if (session.busy) return;
        if (!session.loaded) { session.open(false); return; }
        if (input.length() > 0) { sendOrStop(); return; }
        if (session.waiting()) session.retry(); else session.refresh();
    }

    // ---- Updates from the session ----

    @Override public void changed() {
        boolean copy = !session.loaded && !session.rows.isEmpty();
        progress.setVisibility(!session.loaded && session.busy && !copy ? View.VISIBLE : View.GONE);
        model.setText(copy ? session.busy ? "Updating…" : "Saved copy" : session.writing.equals(Prompts.IMPERSONATE) ? "Writing your message…" : session.writing.equals(Session.PICTURE) ? "Making a picture…" : session.writing.equals(Session.MEMORY) ? "Updating the memory…" : session.points.isEmpty() ? session.model : session.model.isEmpty() ? session.points : session.points + " · " + session.model);
        // The heart belongs to the number, so it goes away together with it.
        boolean hearts = !session.points.isEmpty() && model.getText().toString().startsWith(session.points) && !copy && session.writing.isEmpty();
        if (hearts != (model.getCompoundDrawablesRelative()[0] != null)) model.setCompoundDrawablesRelative(hearts ? Ui.heart(this, 13) : null, null, null, null);
        model.setContentDescription(hearts ? session.points + " points. " + session.model : null);
        if (!behind.equals(session.background) || !faceVersion.equals(Images.version(session.avatar))) backdrop();
        boolean writing = session.busy && !session.writing.isEmpty();
        send.setImageResource(writing ? R.drawable.ic_stop : R.drawable.ic_send);
        send.setContentDescription(writing ? "Stop" : "Send");
        if (finding != null) { collect(); hit = Math.min(hit, hits.size() - 1); }
        adapter.notifyDataSetChanged();
        if (!session.canUndo()) undoBox.setVisibility(View.GONE);
        if (!session.rows.isEmpty() && !opened) { opened = true; follow = true; }
        toEnd();
        quick();
        jump();
    }

    @Override public void typing() {
        if (!adapter.live()) return;
        int at = adapter.getCount() - 1, first = list.getFirstVisiblePosition();
        View v = at >= first && at <= list.getLastVisiblePosition() ? list.getChildAt(at - first) : null;
        if (v != null && v.getTag() instanceof Holder) adapter.fill((Holder) v.getTag(), at);
        toEnd();
    }

    private void toEnd() {
        if (!follow) return;
        list.post(new Runnable() { @Override public void run() { if (follow && list.getCount() > 0) list.setSelection(list.getCount() - 1); } });
    }

    @Override public void problem(String message, String unsent) {
        if (unsent != null && input.length() == 0) { input.setText(unsent); input.setSelection(input.length()); }
        problem.setText(!session.loaded && !session.rows.isEmpty() ? "You're reading the copy saved on this phone. " + message : message);
        problemBox.setVisibility(View.VISIBLE);
    }

    @Override public void deleted(int n) {
        undoText.setText(n == 1 ? "Message deleted" : n + " messages deleted");
        undoBox.setVisibility(View.VISIBLE);
        undoBox.removeCallbacks(tooLate);
        undoBox.postDelayed(tooLate, 10000);
    }

    private View undoBox;
    private TextView undoText;
    private final Runnable tooLate = new Runnable() { @Override public void run() { undoBox.setVisibility(View.GONE); } };

    @Override public void suggestion(String text) { input.setText(text); input.setSelection(input.length()); input.requestFocus(); }

    // ---- Menus ----

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(Menu.NONE, 1, 1, "New chat");
        m.getMenu().add(Menu.NONE, 2, 2, "All chats");
        m.getMenu().add(Menu.NONE, 12, 2, "Character page");
        if (!session.points.isEmpty()) m.getMenu().add(Menu.NONE, 13, 2, "Reward notes");
        m.getMenu().add(Menu.NONE, 6, 3, "Search this chat");
        int length = Lengths.level(session.avatar);
        m.getMenu().add(Menu.NONE, 14, 3, length == 0 ? "Message length" : "Message length: " + app.taproom.core.Length.NAMES[length]);
        m.getMenu().add(Menu.NONE, 10, 3, "Author's Note");
        m.getMenu().add(Menu.NONE, 11, 3, "Memory");
        m.getMenu().add(Menu.NONE, 7, 3, "Model, preset and persona");
        if (!session.parent.isEmpty()) m.getMenu().add(Menu.NONE, 8, 3, "Back to the original chat");
        if (!Appearance.quick()) {
            m.getMenu().add(Menu.NONE, 3, 3, "Write my message for me");
            m.getMenu().add(Menu.NONE, 9, 3, "Make a picture");
        }
        m.getMenu().add(Menu.NONE, 5, 4, "Appearance");
        m.getMenu().add(Menu.NONE, 4, 5, "Refresh");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem i) {
                if (i.getItemId() == 5) {
                    Appearance.open(ChatActivity.this, restyle, session.background.isEmpty() ? null : new Runnable() { @Override public void run() { session.clearBackground(); } });
                    return true;
                }
                if (i.getItemId() == 6) { if (!session.rows.isEmpty()) startFind(); return true; }
                if (i.getItemId() == 7) { setup(); return true; }
                if (i.getItemId() == 12) { person(); return true; }
                if (i.getItemId() == 14) { Lengths.open(ChatActivity.this, session.avatar, session.name); return true; }
                if (i.getItemId() == 13) { AddOns.notes(ChatActivity.this, session); return true; }
                if (session.busy) { Toast.makeText(ChatActivity.this, "Wait for the reply, or stop it first.", Toast.LENGTH_SHORT).show(); return true; }
                switch (i.getItemId()) {
                    case 1: attach(session.avatar, session.name, "", true); break;
                    case 2: chats(); break;
                    case 10: if (session.loaded) Steering.note(ChatActivity.this, session); break;
                    case 11: if (session.loaded) Steering.memory(ChatActivity.this, session); break;
                    case 8: attach(session.avatar, session.name, session.parent, false); break;
                    case 9: if (session.loaded) pictures(); break;
                    case 3: if (session.loaded) writeForMe(); break;
                    default: if (session.loaded) session.refresh(); else session.open(false); break;
                }
                return true;
            }
        });
        m.show();
    }

    private Picker files;

    /** Offers what /sd can draw without typing. */
    private void pictures() {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        all.add(new Picker.Option("you", session.name, "The whole character"));
        all.add(new Picker.Option("face", session.name + "'s face", ""));
        all.add(new Picker.Option("me", "You", "Your persona"));
        all.add(new Picker.Option("scene", "The story so far", ""));
        all.add(new Picker.Option("last", "The last message", ""));
        all.add(new Picker.Option("background", "The surroundings", "Also becomes this chat's background"));
        all.add(new Picker.Option("", "Something else", "Describe it yourself"));
        new Picker(this, "Make a picture of", "-", false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.isEmpty()) {
                    String now = input.getText().toString();
                    if (Painter.Command.read(now) == null) suggestion("/sd " + now);
                    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input, 0);
                    return;
                }
                if (session.busy) return;
                follow = true;
                problemBox.setVisibility(View.GONE);
                session.paint("/sd " + o.value);
                askToNotify();
            }
        }).show().fill(all, "");
    }

    private Viewer viewer;

    private void chats() {
        final Session s = session;
        files = new Picker(this, "Chats with " + s.name, s.file, false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { if (session == s && !o.value.equals(s.file) && !s.busy) attach(s.avatar, s.name, o.value, false); }
        }).withMenu(new Picker.Chosen() {
            @Override public void on(final Picker.Option o) {
                ChatFiles.menu(ChatActivity.this, s.avatar, o.value, new ChatFiles.Done() {
                    @Override public void changed(String name) {
                        if (session != s) return;
                        if (files != null) files.close();
                        // The open chat moves to its new name, or to the latest chat that is left.
                        if (o.value.equals(s.file)) attach(s.avatar, s.name, name == null ? "" : name, false); else chats();
                    }
                });
            }
        }).show();
        final Picker p = files;
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final List<Picker.Option> all = new ArrayList<Picker.Option>();
                String failed = "";
                try {
                    for (JSONObject c : Chat.list(App.client(), s.avatar)) {
                        all.add(ChatFiles.option(ChatActivity.this, c));
                    }
                } catch (IOException e) {
                    failed = Ui.message(e);
                }
                final String problem = failed;
                App.MAIN.post(new Runnable() { @Override public void run() { if (p.open()) p.fill(all, problem); } });
            }
        });
    }

    private void actions(final int index) {
        if (session.busy || index >= session.rows.size()) return;
        final Session.Row r = session.rows.get(index);
        final boolean last = index == session.rows.size() - 1, drawn = !r.pictures.isEmpty() || r.video;
        final List<String> names = new ArrayList<String>();
        names.add(drawn ? "Copy the prompt" : "Copy");
        if (session.loaded && !r.draw.isEmpty()) names.add("Draw this again");
        // The copy on this phone can be read, but not changed.
        if (session.loaded) {
            names.add("Edit");
            if (last && !drawn && !r.hidden && (r.mine || index > 0)) names.add(r.mine ? "Get a reply" : "Write another version");
            if (last && !drawn && !r.mine && !r.hidden) names.add("Continue this reply");
            names.add(r.hidden ? "Show to the AI again" : "Hide from the AI");
            names.add("Branch from here");
            names.add("Delete");
            if (!last) names.add("Delete from here down");
        }
        new AlertDialog.Builder(this).setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int i) {
                String a = names.get(i);
                if (a.startsWith("Copy")) Crash.copy(ChatActivity.this, r.draw.isEmpty() ? r.text : r.draw);
                else if (a.startsWith("Draw")) suggestion("/sd extend=false " + r.draw);
                else if (a.equals("Edit")) edit(index, r.text);
                else if (a.startsWith("Get") || a.startsWith("Write")) { follow = true; session.retry(); }
                else if (a.startsWith("Continue")) { follow = true; session.generate(Prompts.CONTINUE); }
                else if (a.startsWith("Hide") || a.startsWith("Show")) session.hide(index, a.startsWith("Hide"));
                else if (a.startsWith("Branch")) session.branch(index, new Session.Branched() {
                    @Override public void to(String file) {
                        if (isDestroyed()) return;
                        attach(session.avatar, session.name, file, false);
                        Toast.makeText(ChatActivity.this, "You're in a new branch. The original chat is unchanged.", Toast.LENGTH_LONG).show();
                    }
                });
                else delete(index, a.length() > 6);
            }
        }).show();
    }

    private void edit(final int index, String text) {
        final EditText e = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(text);
        e.setMaxLines(14);
        e.setGravity(Gravity.TOP);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        box.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Edit message").setView(box).setPositiveButton("Save", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface x, int w) { session.edit(index, e.getText().toString()); }
        }).setNegativeButton("Cancel", null).create();
        d.setCanceledOnTouchOutside(false);
        d.show();
    }

    private void delete(final int index, final boolean after) {
        // One message can be put back for a while, so it needs no question first.
        if (!after) { session.delete(index, false); return; }
        int n = session.rows.size() - index;
        new AlertDialog.Builder(this).setMessage("Delete this message and the " + (n - 1) + " after it? They are removed from the server too.")
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { session.delete(index, true); } })
                .setNegativeButton("Cancel", null).show();
    }

    // ---- Rows ----

    private static final class Holder {
        LinearLayout line, bubble, swipes, pictures;
        TextView time, name, thoughts, text, count;
        ImageButton left, right;
        int position;
        /** Where the searched words first stand in the text, or -1. */
        int found = -1;
    }

    /** Pulls the last reply aside to see its other versions. */
    private final class Pull implements View.OnTouchListener {
        private final Holder h;
        private float x, y;
        private boolean pulling;

        Pull(Holder h) { this.h = h; }

        @Override public boolean onTouch(View v, MotionEvent e) {
            float dx = e.getRawX() - x, dy = e.getRawY() - y;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getRawX();
                    y = e.getRawY();
                    pulling = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!pulling) {
                        if (Math.abs(dx) < Ui.dp(ChatActivity.this, 12) || Math.abs(dx) < Math.abs(dy) * 1.5f || !adapter.pulls(h.position)) return false;
                        pulling = true;
                        list.requestDisallowInterceptTouchEvent(true);
                        // The pull must not count as a tap as well.
                        MotionEvent c = MotionEvent.obtain(e);
                        c.setAction(MotionEvent.ACTION_CANCEL);
                        v.onTouchEvent(c);
                        c.recycle();
                    }
                    v.setTranslationX(adapter.pulls(h.position) && adapter.leads(dx < 0 ? 1 : -1) ? dx * 0.6f : dx * 0.15f);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!pulling) return false;
                    pulling = false;
                    v.animate().translationX(0).setDuration(160).start();
                    int step = dx < 0 ? 1 : -1;
                    if (e.getActionMasked() == MotionEvent.ACTION_CANCEL || !adapter.pulls(h.position) || !adapter.leads(step)) return true;
                    // A new version takes a longer pull, because the model has to write it.
                    if (Math.abs(dx) >= Ui.dp(ChatActivity.this, adapter.writes(step) ? 110 : 60)) adapter.swipe(step);
                    return true;
                default:
                    return pulling;
            }
        }
    }

    private final class Rows extends BaseAdapter {
        /** A new reply gets a row of its own at the end. Other kinds change the last row. */
        private boolean extra() { return session.busy && (session.writing.equals(Session.PICTURE) || session.writing.equals(Prompts.NORMAL)) && !session.rows.isEmpty() && (session.writing.equals(Session.PICTURE) || session.waiting() || !session.liveText.isEmpty() || !session.liveThoughts.isEmpty()); }

        boolean live() { return session.busy && (extra() || !session.rows.isEmpty() && (session.writing.equals(Prompts.SWIPE) || session.writing.equals(Prompts.CONTINUE))); }

        private boolean extraShown;

        @Override public void notifyDataSetChanged() { extraShown = session != null && extra(); super.notifyDataSetChanged(); }

        @Override public int getCount() { return session == null ? 0 : session.rows.size() + (extraShown ? 1 : 0); }

        @Override public Object getItem(int i) { return i; }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) old = make();
            fill((Holder) old.getTag(), i);
            return old;
        }

        private View make() {
            final ChatActivity c = ChatActivity.this;
            final Holder h = new Holder();
            LinearLayout row = Ui.column(c);
            row.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
            h.time = Ui.text(c, "", 12, 0xFFE6E2F0);
            h.time.setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4));
            h.time.setBackground(Ui.round(c, 0xA6121016, 12));
            LinearLayout.LayoutParams tp = Ui.size(Ui.WRAP, Ui.WRAP);
            tp.gravity = Gravity.CENTER_HORIZONTAL;
            tp.topMargin = Ui.dp(c, 6);
            tp.bottomMargin = Ui.dp(c, 12);
            row.addView(h.time, tp);
            h.line = Ui.row(c);
            row.addView(h.line, Ui.size(Ui.FILL, Ui.WRAP));
            h.bubble = Ui.column(c);
            h.bubble.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 12));
            h.line.addView(h.bubble, Ui.size(Ui.WRAP, Ui.WRAP));
            h.name = Ui.text(c, "", 13, Ui.ACTION);
            h.bubble.addView(h.name);
            h.thoughts = Ui.text(c, "", Appearance.textSize() - 2, Ui.ACTION);
            h.thoughts.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8));
            h.thoughts.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (!openThoughts.remove(h.position)) openThoughts.add(h.position); follow = false; fill(h, h.position); }
            });
            h.bubble.addView(h.thoughts);
            h.pictures = Ui.column(c);
            h.bubble.addView(h.pictures);
            h.text = Ui.text(c, "", Appearance.textSize(), Ui.TEXT);
            h.text.setLineSpacing(0, 1.15f);
            h.bubble.addView(h.text);
            h.swipes = Ui.row(c);
            h.left = Ui.icon(c, R.drawable.ic_left, "Previous version", Ui.TEXT);
            h.right = Ui.icon(c, R.drawable.ic_right, "Next version", Ui.TEXT);
            h.count = Ui.text(c, "", 14, Ui.ACTION);
            h.left.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { swipe(-1); } });
            h.right.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { swipe(1); } });
            h.swipes.addView(h.left);
            h.swipes.addView(h.count);
            h.swipes.addView(h.right);
            h.bubble.addView(h.swipes);
            h.bubble.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { actions(h.position); } });
            h.bubble.setOnTouchListener(new Pull(h));
            row.setTag(h);
            return row;
        }

        /** Whether the message can be pulled: only the last reply has versions. */
        boolean pulls(int i) {
            if (session.busy || !session.loaded || i != session.rows.size() - 1) return false;
            Session.Row r = session.rows.get(i);
            return !r.mine && !r.hidden && r.pictures.isEmpty() && !r.video && (session.rows.size() > 1 || r.swipes > 1);
        }

        /** Whether there is something to go to on that side. Left of the first version there isn't. */
        boolean leads(int step) { return step > 0 || session.rows.size() == 1 || session.rows.get(session.rows.size() - 1).swipe > 0; }

        /** Whether this step writes a new version instead of showing one that exists. */
        boolean writes(int step) { Session.Row r = session.rows.get(session.rows.size() - 1); return step > 0 && session.rows.size() > 1 && r.swipe + 1 >= Math.max(1, r.swipes); }

        void swipe(int step) {
            if (session.busy || !session.loaded || session.rows.isEmpty()) return;
            Session.Row r = session.rows.get(session.rows.size() - 1);
            int to = r.swipe + step;
            follow = true;
            // Greetings are written by the character's author, so they go round instead of being generated.
            if (session.rows.size() == 1) { if (r.swipes > 1) session.swipeTo((to + r.swipes) % r.swipes); return; }
            if (to >= Math.max(1, r.swipes)) session.generate(Prompts.SWIPE); else if (to >= 0) session.swipeTo(to);
        }

        private void gallery(final Holder h, final Session.Row r) {
            int n = r == null ? 0 : r.pictures.size();
            while (h.pictures.getChildCount() > n) h.pictures.removeViewAt(n);
            for (int k = 0; k < n; k++) {
                final String path = r.pictures.get(k);
                ImageView v = (ImageView) h.pictures.getChildAt(k);
                if (v == null) {
                    v = Ui.picture(ChatActivity.this, 0, 0, 12);
                    v.setAdjustViewBounds(true);
                    v.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                    LinearLayout.LayoutParams p = Ui.size(Ui.dp(ChatActivity.this, 260), Ui.WRAP);
                    p.topMargin = p.bottomMargin = Ui.dp(ChatActivity.this, 4);
                    h.pictures.addView(v, p);
                    v.setOnLongClickListener(new View.OnLongClickListener() { @Override public boolean onLongClick(View w) { actions(h.position); return true; } });
                }
                v.setContentDescription(r.draw.isEmpty() ? "Picture" : "Picture: " + r.draw);
                v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View w) { viewer = Viewer.one(ChatActivity.this, path, r.draw); } });
                if (path.equals(v.getTag()) && v.getDrawable() != null) continue;
                v.setTag(path);
                v.setImageDrawable(null);
                // Holds the place, so that the list doesn't jump when the picture arrives.
                v.setMinimumHeight(Ui.dp(ChatActivity.this, 260));
                final ImageView into = v;
                Images.load(Images.CHAT, path, new Images.Done() {
                    @Override public void got(Bitmap b) { if (!path.equals(into.getTag())) return; into.setMinimumHeight(0); into.setImageBitmap(b); toEnd(); }
                });
            }
        }

        void fill(Holder h, int i) {
            h.position = i;
            boolean end = i == getCount() - 1, writing = end && live(), fresh = i >= session.rows.size();
            Session.Row r = fresh ? null : session.rows.get(i);
            boolean mine = r != null && r.mine;
            String text = r == null ? "" : r.shown, thoughts = r == null ? "" : r.thoughts;
            if (writing) {
                text = session.writing.equals(Prompts.CONTINUE) ? text + " " + session.liveText : session.liveText;
                if (!session.writing.equals(Prompts.CONTINUE)) thoughts = session.liveThoughts;
            }
            // The character speaks from the left and the person from the right.
            h.line.setGravity(mine ? Gravity.END : Gravity.START);
            h.line.setPadding(Ui.dp(ChatActivity.this, mine ? 56 : 12), 0, Ui.dp(ChatActivity.this, mine ? 12 : 32), 0);
            if (h.bubble.getTag() == null || (Boolean) h.bubble.getTag() != mine) {
                h.bubble.setTag(mine);
                h.bubble.setBackground(Ui.press(ChatActivity.this, Ui.round(ChatActivity.this, mine ? Appearance.mine() : Appearance.theirs(), 18), 18));
            }
            // A time appears at the start and wherever the chat paused.
            long before = i > 0 && i - 1 < session.rows.size() ? session.rows.get(i - 1).time : 0;
            boolean stamp = r != null && r.time > 0 && (i == 0 || Math.abs(r.time - before) > 10 * DateUtils.MINUTE_IN_MILLIS);
            h.time.setVisibility(stamp ? View.VISIBLE : View.GONE);
            if (stamp) h.time.setText(DateUtils.formatDateTime(ChatActivity.this, r.time, DateUtils.FORMAT_SHOW_TIME | (DateUtils.isToday(r.time) ? 0 : DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL)));
            String who = r == null || r.name.isEmpty() ? session.name : r.name;
            boolean drawn = r != null && (!r.pictures.isEmpty() || r.video);
            if (r != null && r.hidden && !drawn) who += " · hidden from the model";
            h.name.setText(who);
            // The side already tells who speaks, unless the name isn't the one at the top of the screen.
            h.name.setVisibility(r != null && (r.hidden && !drawn || !mine && !who.equals(session.name)) ? View.VISIBLE : View.GONE);
            h.bubble.setContentDescription(writing ? null : who + ": " + (drawn && text.isEmpty() ? "Picture" : text));
            h.bubble.setAlpha(r != null && r.hidden && !drawn ? 0.6f : 1f);
            h.thoughts.setVisibility(thoughts.isEmpty() ? View.GONE : View.VISIBLE);
            if (!thoughts.isEmpty()) h.thoughts.setText(openThoughts.contains(i) ? "Hide reasoning\n\n" + thoughts : writing && text.isEmpty() ? "Reasoning… Tap to read" : "Show reasoning");
            if (writing && text.trim().isEmpty()) h.text.setText(session.writing.equals(Session.PICTURE) ? "Making a picture…" : thoughts.isEmpty() ? "Writing…" : "");
            else {
                android.text.SpannableStringBuilder shown = Rich.format(text);
                h.found = finding == null ? -1 : Rich.mark(shown, finding);
                h.text.setText(shown);
            }
            h.text.setVisibility(drawn && !writing && text.isEmpty() ? View.GONE : View.VISIBLE);
            gallery(h, r);
            boolean greeting = session.rows.size() == 1;
            boolean choices = session.loaded && end && !writing && !drawn && r != null && !mine && !r.hidden && (!greeting || r.swipes > 1);
            h.swipes.setVisibility(choices ? View.VISIBLE : View.GONE);
            if (choices) {
                int all = Math.max(1, r.swipes);
                h.count.setText((r.swipe + 1) + " / " + all);
                h.left.setEnabled(r.swipe > 0 || greeting);
                h.left.setAlpha(r.swipe > 0 || greeting ? 1f : 0.3f);
                h.right.setContentDescription(r.swipe + 1 < all || greeting ? "Next version" : "Write another version");
            }
        }
    }
}
