package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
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
import java.util.Set;

import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.Prompts;

public class ChatActivity extends Activity implements Session.Screen {
    private Session session;
    private final Rows adapter = new Rows();
    private final Set<Integer> openThoughts = new HashSet<Integer>();
    private ListView list;
    private EditText input;
    private ImageButton send;
    private TextView title, model, problem;
    private View problemBox;
    private ProgressBar progress;
    /** Whether the list keeps showing the end while a reply grows. Dragging the list turns it off. */
    private boolean follow = true;
    private boolean opened;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build();
        Intent i = getIntent();
        String file = state != null ? state.getString("file", "") : i.getStringExtra("file");
        attach(i.getStringExtra("avatar"), i.getStringExtra("name"), file == null ? "" : file, false);
        input.setText(App.notes().getString("draft:" + session.avatar, ""));
        input.setSelection(input.length());
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putString("file", session.file); }

    @Override protected void onStart() { super.onStart(); session.screen = this; changed(); session.refresh(); }

    @Override protected void onStop() {
        super.onStop();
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
        title.setText(name);
        backdrop();
        if (!s.loaded && !s.busy) s.open(startNew);
        changed();
    }

    /** Puts the character's picture behind the whole window, so that the keyboard doesn't squeeze it. */
    private void backdrop() {
        final Session s = session;
        getWindow().setBackgroundDrawable(new Cover(null));
        if (App.notes().getBoolean("plain", false)) return;
        Images.load(Images.FULL, s.avatar, new Images.Done() {
            @Override public void got(Bitmap b) { if (session == s && !isDestroyed() && !App.notes().getBoolean("plain", false)) getWindow().setBackgroundDrawable(new Cover(b)); }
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
        LinearLayout words = Ui.column(this);
        words.setPadding(Ui.dp(this, 4), 0, 0, 0);
        title = Ui.title(this, "", 18);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        model = Ui.text(this, "", 12, Ui.ACTION);
        model.setSingleLine(true);
        model.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        words.addView(title);
        words.addView(model);
        top.addView(words, Ui.grow(Ui.WRAP));
        final ImageButton more = Ui.icon(this, R.drawable.ic_more, "Chat options", Ui.TEXT);
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { menu(more); } });
        top.addView(more);
        page.addView(top);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        View foot = new View(this);
        foot.setLayoutParams(new AbsListView.LayoutParams(Ui.FILL, Ui.dp(this, 12)));
        list.addFooterView(foot, null, false);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScroll(AbsListView v, int first, int visible, int total) { }

            @Override public void onScrollStateChanged(AbsListView v, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) follow = false;
                if (state == SCROLL_STATE_IDLE) follow = list.getLastVisiblePosition() >= list.getCount() - 1;
            }
        });
        list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { if (b - t != ob - ot) toEnd(); }
        });
        body.addView(list, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        progress = new ProgressBar(this);
        body.addView(progress, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        page.addView(body, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));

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

    private void sendOrStop() {
        if (session.busy) { if (!session.writing.isEmpty()) session.stop(); return; }
        if (!session.loaded) return;
        problemBox.setVisibility(View.GONE);
        String text = input.getText().toString().trim();
        follow = true;
        if (text.isEmpty()) {
            boolean waiting = !session.rows.isEmpty() && session.rows.get(session.rows.size() - 1).mine;
            if (waiting) session.retry(); else Toast.makeText(this, "Write a message first.", Toast.LENGTH_SHORT).show();
            return;
        }
        input.setText("");
        session.send(text);
    }

    private void again() {
        if (session.busy) return;
        if (!session.loaded) { session.open(false); return; }
        if (input.length() > 0) { sendOrStop(); return; }
        if (!session.rows.isEmpty() && session.rows.get(session.rows.size() - 1).mine) session.retry(); else session.refresh();
    }

    // ---- Updates from the session ----

    @Override public void changed() {
        progress.setVisibility(!session.loaded && session.busy ? View.VISIBLE : View.GONE);
        model.setText(session.writing.equals(Prompts.IMPERSONATE) ? "Writing your message…" : session.model);
        boolean writing = session.busy && !session.writing.isEmpty();
        send.setImageResource(writing ? R.drawable.ic_stop : R.drawable.ic_send);
        send.setContentDescription(writing ? "Stop" : "Send");
        adapter.notifyDataSetChanged();
        if (session.loaded && !opened) { opened = true; follow = true; }
        toEnd();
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
        problem.setText(message);
        problemBox.setVisibility(View.VISIBLE);
    }

    @Override public void suggestion(String text) { input.setText(text); input.setSelection(input.length()); input.requestFocus(); }

    // ---- Menus ----

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(Menu.NONE, 1, 1, "New chat");
        m.getMenu().add(Menu.NONE, 2, 2, "All chats");
        m.getMenu().add(Menu.NONE, 3, 3, "Write my message for me");
        final boolean plain = App.notes().getBoolean("plain", false);
        m.getMenu().add(Menu.NONE, 5, 4, plain ? "Show background picture" : "Hide background picture");
        m.getMenu().add(Menu.NONE, 4, 5, "Refresh");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem i) {
                if (i.getItemId() == 5) { App.notes().edit().putBoolean("plain", !plain).apply(); backdrop(); return true; }
                if (session.busy) { Toast.makeText(ChatActivity.this, "Wait for the reply, or stop it first.", Toast.LENGTH_SHORT).show(); return true; }
                switch (i.getItemId()) {
                    case 1: attach(session.avatar, session.name, "", true); break;
                    case 2: chats(); break;
                    case 3: if (session.loaded) session.generate(Prompts.IMPERSONATE); break;
                    default: if (session.loaded) session.refresh(); else session.open(false); break;
                }
                return true;
            }
        });
        m.show();
    }

    private void chats() {
        final Session s = session;
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final List<String> files = new ArrayList<String>();
                final List<CharSequence> labels = new ArrayList<CharSequence>();
                String failed = null;
                try {
                    for (JSONObject c : Chat.list(App.client(), s.avatar)) {
                        String file = Chat.plainName(J.str(c, "file_name")), last = J.str(c, "mes").replaceAll("[*#`\\s]+", " ").trim();
                        long t = Chat.when(c.opt("last_mes"));
                        files.add(file);
                        labels.add((file.equals(s.file) ? "● " : "") + (t > 0 ? DateUtils.formatDateTime(ChatActivity.this, t, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL) + " · " : "")
                                + J.integer(c, "chat_items", 0) + " messages\n" + (last.length() > 90 ? last.substring(0, 90) + "…" : last));
                    }
                } catch (IOException e) {
                    failed = Ui.message(e);
                }
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (isDestroyed() || session != s) return;
                        if (problem != null) { problem(problem, null); return; }
                        new AlertDialog.Builder(ChatActivity.this).setTitle("Chats with " + s.name).setItems(labels.toArray(new CharSequence[0]), new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int i) { if (!files.get(i).equals(session.file) && !session.busy) attach(s.avatar, s.name, files.get(i), false); }
                        }).setNegativeButton("Close", null).show();
                    }
                });
            }
        });
    }

    private void actions(final int index) {
        if (session.busy || index >= session.rows.size()) return;
        final Session.Row r = session.rows.get(index);
        final boolean last = index == session.rows.size() - 1;
        final List<String> names = new ArrayList<String>();
        names.add("Copy");
        names.add("Edit");
        if (last && !r.hidden && (r.mine || index > 0)) names.add(r.mine ? "Get a reply" : "Write another version");
        if (last && !r.mine && !r.hidden) names.add("Continue this reply");
        names.add("Delete");
        if (!last) names.add("Delete from here down");
        new AlertDialog.Builder(this).setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int i) {
                String a = names.get(i);
                if (a.equals("Copy")) Crash.copy(ChatActivity.this, r.text);
                else if (a.equals("Edit")) edit(index, r.text);
                else if (a.startsWith("Get") || a.startsWith("Write")) { follow = true; session.retry(); }
                else if (a.startsWith("Continue")) { follow = true; session.generate(Prompts.CONTINUE); }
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
        int n = session.rows.size() - index;
        new AlertDialog.Builder(this).setMessage(after ? "Delete this message and the " + (n - 1) + " after it? They are removed from the server too." : "Delete this message? It is removed from the server too.")
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { session.delete(index, after); } })
                .setNegativeButton("Cancel", null).show();
    }

    // ---- Rows ----

    private static final class Holder {
        LinearLayout line, bubble, swipes;
        TextView time, name, thoughts, text, count;
        ImageButton left, right;
        int position;
    }

    private final class Rows extends BaseAdapter {
        /** A new reply gets a row of its own at the end. Other kinds change the last row. */
        private boolean extra() { return session.busy && session.writing.equals(Prompts.NORMAL) && !session.rows.isEmpty() && (session.rows.get(session.rows.size() - 1).mine || !session.liveText.isEmpty() || !session.liveThoughts.isEmpty()); }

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
            h.thoughts = Ui.text(c, "", 14, Ui.ACTION);
            h.thoughts.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8));
            h.thoughts.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (!openThoughts.remove(h.position)) openThoughts.add(h.position); follow = false; fill(h, h.position); }
            });
            h.bubble.addView(h.thoughts);
            h.text = Ui.text(c, "", 16, Ui.TEXT);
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
            row.setTag(h);
            return row;
        }

        private void swipe(int step) {
            if (session.busy || session.rows.isEmpty()) return;
            Session.Row r = session.rows.get(session.rows.size() - 1);
            int to = r.swipe + step;
            follow = true;
            // Greetings are written by the character's author, so they go round instead of being generated.
            if (session.rows.size() == 1) { if (r.swipes > 1) session.swipeTo((to + r.swipes) % r.swipes); return; }
            if (to >= Math.max(1, r.swipes)) session.generate(Prompts.SWIPE); else if (to >= 0) session.swipeTo(to);
        }

        void fill(Holder h, int i) {
            h.position = i;
            boolean end = i == getCount() - 1, writing = end && live(), fresh = i >= session.rows.size();
            Session.Row r = fresh ? null : session.rows.get(i);
            boolean mine = r != null && r.mine;
            String text = r == null ? "" : r.text, thoughts = r == null ? "" : r.thoughts;
            if (writing) {
                text = session.writing.equals(Prompts.CONTINUE) ? text + " " + session.liveText : session.liveText;
                if (!session.writing.equals(Prompts.CONTINUE)) thoughts = session.liveThoughts;
            }
            // The character speaks from the left and the person from the right.
            h.line.setGravity(mine ? Gravity.END : Gravity.START);
            h.line.setPadding(Ui.dp(ChatActivity.this, mine ? 56 : 12), 0, Ui.dp(ChatActivity.this, mine ? 12 : 32), 0);
            if (h.bubble.getTag() == null || (Boolean) h.bubble.getTag() != mine) {
                h.bubble.setTag(mine);
                h.bubble.setBackground(Ui.press(ChatActivity.this, Ui.round(ChatActivity.this, mine ? Ui.MINE : Ui.THEIRS, 18), 18));
            }
            // A time appears at the start and wherever the chat paused.
            long before = i > 0 && i - 1 < session.rows.size() ? session.rows.get(i - 1).time : 0;
            boolean stamp = r != null && r.time > 0 && (i == 0 || Math.abs(r.time - before) > 10 * DateUtils.MINUTE_IN_MILLIS);
            h.time.setVisibility(stamp ? View.VISIBLE : View.GONE);
            if (stamp) h.time.setText(DateUtils.formatDateTime(ChatActivity.this, r.time, DateUtils.FORMAT_SHOW_TIME | (DateUtils.isToday(r.time) ? 0 : DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL)));
            String who = r == null || r.name.isEmpty() ? session.name : r.name;
            if (r != null && r.hidden) who += " · hidden from the model";
            h.name.setText(who);
            // The side already tells who speaks, unless the name isn't the one at the top of the screen.
            h.name.setVisibility(r != null && (r.hidden || !mine && !who.equals(session.name)) ? View.VISIBLE : View.GONE);
            h.bubble.setContentDescription(writing ? null : who + ": " + text);
            h.bubble.setAlpha(r != null && r.hidden ? 0.6f : 1f);
            h.thoughts.setVisibility(thoughts.isEmpty() ? View.GONE : View.VISIBLE);
            if (!thoughts.isEmpty()) h.thoughts.setText(openThoughts.contains(i) ? "Hide reasoning\n\n" + thoughts : writing && text.isEmpty() ? "Reasoning… Tap to read" : "Show reasoning");
            h.text.setText(writing && text.trim().isEmpty() ? (thoughts.isEmpty() ? "Writing…" : "") : Rich.format(text));
            boolean greeting = session.rows.size() == 1;
            boolean choices = end && !writing && r != null && !mine && !r.hidden && (!greeting || r.swipes > 1);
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
