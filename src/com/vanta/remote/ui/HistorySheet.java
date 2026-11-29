package com.vanta.remote.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.vanta.remote.util.History;

import java.util.List;

/** 连接历史弹层（首页与控制端共用）。 */
public final class HistorySheet {

    public interface Pick {
        void onPick(History.Entry e);
    }

    private HistorySheet() {
    }

    /**
     * 展示历史列表。
     *
     * @param pick      选中某条记录（通常是回填参数）
     * @param onChanged 记录发生变化（删除/清空）后的回调，用于刷新调用方界面
     */
    public static void show(final Activity act, final Pick pick, final Runnable onChanged) {
        final List<History.Entry> list = History.load(act);
        LinearLayout box = Ui.column(act);

        if (list.isEmpty()) {
            TextView empty = Ui.text(act, "还没有连接记录。\n成功连接一次后会自动记在这里。", 13f, Ui.TEXT_DIM);
            empty.setLineSpacing(Ui.dp(act, 5), 1f);
            empty.setPadding(0, Ui.dp(act, 6), 0, Ui.dp(act, 10));
            box.addView(empty);
            Ui.sheet(act, "最近连接", box).show();
            return;
        }

        final Dialog[] holder = new Dialog[1];
        for (final History.Entry e : list) {
            LinearLayout row = Ui.row(act);
            row.setBackground(Ui.ripple(0x22FFFFFF, Ui.solid(0x00000000, 14, act)));
            int p = Ui.dp(act, 14);
            row.setPadding(p, Ui.dp(act, 12), p, Ui.dp(act, 12));
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (holder[0] != null) holder[0].dismiss();
                    if (pick != null) pick.onPick(e);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDelete(act, e, holder[0], onChanged);
                    return true;
                }
            });

            LinearLayout left = Ui.column(act);
            left.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView title = Ui.text(act, e.title(), 15f, Ui.TEXT);
            title.setTypeface(Ui.SANS_MED);
            left.addView(title);
            TextView sub = Ui.text(act, e.subtitle(), 11.5f, Ui.TEXT_DIM);
            sub.setPadding(0, Ui.dp(act, 3), 0, 0);
            left.addView(sub);
            row.addView(left);

            LinearLayout right = Ui.column(act);
            right.setGravity(Gravity.END);
            TextView when = Ui.text(act, History.when(e.lastAt), 11f, Ui.TEXT_FAINT);
            when.setGravity(Gravity.END);
            right.addView(when);
            if (e.count > 1) {
                TextView cnt = Ui.text(act, "连过 " + e.count + " 次", 10.5f, Ui.TEXT_FAINT);
                cnt.setGravity(Gravity.END);
                cnt.setPadding(0, Ui.dp(act, 2), 0, 0);
                right.addView(cnt);
            }
            row.addView(right);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(act, 6);
            row.setLayoutParams(lp);
            box.addView(row);
        }

        LinearLayout footer = Ui.column(act);
        TextView clear = Ui.secondaryButton(act, "清空历史", new View.OnClickListener() {
            @Override
            public void onClick(final View v) {
                new AlertDialog.Builder(act)
                        .setTitle("清空连接历史？")
                        .setMessage("只删除本机记录，不影响配对关系。")
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                History.clear(act);
                                if (holder[0] != null) holder[0].dismiss();
                                if (onChanged != null) onChanged.run();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 46));
        clear.setLayoutParams(clp);
        footer.addView(clear);

        TextView hint = Ui.faint(act, "点按记录可回填参数 · 长按删除单条");
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(act, 10), 0, 0);
        footer.addView(hint);

        Dialog d = Ui.sheet(act, "最近连接", box, footer);
        holder[0] = d;
        d.show();
    }

    private static void confirmDelete(final Activity act, final History.Entry e,
                                      final Dialog sheet, final Runnable onChanged) {
        new AlertDialog.Builder(act)
                .setTitle("删除这条记录？")
                .setMessage(e.title() + "\n" + e.subtitle())
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        History.remove(act, e.key());
                        if (sheet != null) sheet.dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
