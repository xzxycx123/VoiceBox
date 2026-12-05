package app.voicebox;

import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

final class VoicePicker extends LinearLayout {
    interface Actions {
        void select(VoiceLibrary.Clip clip);
        void play(VoiceLibrary.Clip clip);
    }

    private final VoiceLibrary library;
    private final Actions actions;
    private final LinearLayout tabs;
    private final GridView list;
    private final ClipAdapter adapter = new ClipAdapter();
    private List<VoiceLibrary.Clip> clips = Collections.emptyList();
    private String category;
    private String query = "";
    private String selectedPath;

    VoicePicker(Context context, VoiceLibrary library, String selected,
                boolean searchable, boolean wide, Actions actions) {
        super(context);
        this.library = library;
        VoiceLibrary.Clip initial = library.selected(selected);
        selectedPath = initial == null ? "" : initial.path();
        this.actions = actions;
        setOrientation(VERTICAL);
        setFocusableInTouchMode(true);
        LinearLayout filters = wide ? Ui.row(context) : Ui.column(context);
        addView(filters, -1, -2);
        if (searchable) {
            EditText search = new EditText(context);
            search.setSingleLine();
            search.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_SEARCH);
            search.setTextSize(14);
            search.setHint("搜索语音名称");
            search.setContentDescription("搜索语音名称");
            Ui.padding(search, 12, 0, 12, 0);
            search.setBackground(Ui.background(context, Ui.PAPER, 12, Ui.LINE));
            LayoutParams searchParams = new LayoutParams(wide ? Ui.dp(context, 170) : -1, Ui.dp(context, 42));
            if (wide) searchParams.rightMargin = Ui.dp(context, 8);
            filters.addView(search, searchParams);
            if (!wide) Ui.gap(filters, 5);
            search.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_SEARCH) return false;
                context.getSystemService(android.view.inputmethod.InputMethodManager.class)
                        .hideSoftInputFromWindow(search.getWindowToken(), 0);
                return true;
            });
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    query = s.toString();
                    refresh();
                }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        HorizontalScrollView tabScroll = new HorizontalScrollView(context);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabs = Ui.row(context);
        tabScroll.addView(tabs);
        filters.addView(tabScroll, new LayoutParams(wide ? 0 : -1, Ui.dp(context, 43), wide ? 1 : 0));
        Ui.gap(this, 4);

        TextView empty = Ui.text(context, "没有找到语音", 14, Ui.MUTED, false);
        Ui.padding(empty, 8, 12, 8, 12);
        addView(empty, -1, -2);
        list = new GridView(context);
        list.setNumColumns(wide ? 2 : 1);
        list.setHorizontalSpacing(Ui.dp(context, 10));
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        list.setAdapter(adapter);
        addView(list, new LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);
        addTab(null, "全部");
        for (String item : library.categories) addTab(item, item);
        refresh();
        requestFocus();
    }

    void setSelectedPath(String selected) {
        VoiceLibrary.Clip clip = library.selected(selected);
        selectedPath = clip == null ? "" : clip.path();
        adapter.notifyDataSetChanged();
    }

    void showCategory(String key) {
        category = key;
        for (int index = 0; index < tabs.getChildCount(); index++) {
            TextView item = (TextView) tabs.getChildAt(index);
            boolean active = Objects.equals(key, item.getTag());
            item.setSelected(active);
            Ui.buttonStyle(item, active ? Ui.GREEN : Ui.PALE, active ? Color.WHITE : Ui.GREEN, 12);
        }
        refresh();
    }

    private void addTab(String key, String title) {
        TextView tab = Ui.button(getContext(), title, key == null);
        LayoutParams params = new LayoutParams(-2, Ui.dp(getContext(), 40));
        params.rightMargin = Ui.dp(getContext(), 6);
        tabs.addView(tab, params);
        tab.setTag(key);
        tab.setOnClickListener(view -> showCategory(key));
        tab.setSelected(key == null);
    }

    private void refresh() {
        clips = library.filter(category, query);
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private final class ClipAdapter extends BaseAdapter {
        @Override public int getCount() { return clips.size(); }
        @Override public VoiceLibrary.Clip getItem(int position) { return clips.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Context context = parent.getContext();
            ClipRow row = convertView instanceof ClipRow old ? old : new ClipRow(context);
            VoiceLibrary.Clip clip = getItem(position);
            row.title.setText(clip.title());
            boolean active = clip.path().equals(selectedPath);
            row.subtitle.setText(active ? clip.category() + " · 已选" : clip.category());
            Ui.buttonStyle(row.title, active ? Ui.PALE : Color.TRANSPARENT,
                    active ? Ui.GREEN : Ui.INK, 8);
            row.title.setOnClickListener(v -> {
                actions.select(clip);
                notifyDataSetChanged();
            });
            row.play.setContentDescription("播放 " + clip.title());
            row.play.setOnClickListener(v -> actions.play(clip));
            return row;
        }
    }

    private static final class ClipRow extends LinearLayout {
        final TextView title;
        final TextView subtitle;
        final TextView play;

        ClipRow(Context context) {
            super(context);
            setGravity(android.view.Gravity.CENTER_VERTICAL);
            Ui.padding(this, 0, 1, 0, 1);
            LinearLayout names = Ui.column(context);
            title = Ui.text(context, "", 14, Ui.INK, true);
            title.setFocusable(true);
            Ui.ellipsize(title);
            Ui.padding(title, 7, 0, 5, 0);
            names.addView(title, -1, Ui.dp(context, 30));
            subtitle = Ui.text(context, "", 11, Ui.MUTED, false);
            Ui.ellipsize(subtitle);
            Ui.padding(subtitle, 7, 0, 5, 0);
            names.addView(subtitle, -1, Ui.dp(context, 16));
            names.setOnClickListener(view -> title.performClick());
            addView(names, new LayoutParams(0, -2, 1));
            play = Ui.button(context, "▶", false);
            LayoutParams playParams = new LayoutParams(Ui.dp(context, 44), Ui.dp(context, 44));
            playParams.leftMargin = Ui.dp(context, 4);
            addView(play, playParams);
        }
    }
}
