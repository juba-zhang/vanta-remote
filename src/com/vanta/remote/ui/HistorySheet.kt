package com.vanta.remote.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.DialogInterface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

import com.vanta.remote.util.History

/** 连接历史弹层（首页与控制端共用）。 */
object HistorySheet {

    interface Pick {
        fun onPick(e: History.Entry)
    }

    /**
     * 展示历史列表。
     *
     * @param pick      选中某条记录（通常是回填参数）
     * @param onChanged 记录发生变化（删除/清空）后的回调，用于刷新调用方界面
     */
    @JvmStatic
    fun show(act: Activity, pick: Pick?, onChanged: Runnable?) {
        val list = History.load(act)
        val box = Ui.column(act)

        if (list.isEmpty()) {
            val empty = Ui.text(act, "还没有连接记录。\n成功连接一次后会自动记在这里。", 13f, Ui.TEXT_DIM)
            empty.setLineSpacing(Ui.dp(act, 5f).toFloat(), 1f)
            empty.setPadding(0, Ui.dp(act, 6f), 0, Ui.dp(act, 10f))
            box.addView(empty)
            Ui.sheet(act, "最近连接", box).show()
            return
        }

        val holder = arrayOfNulls<Dialog>(1)
        for (e in list) {
            val row = Ui.row(act)
            row.background = Ui.ripple(0x22FFFFFF, Ui.solid(0x00000000, 14f, act))
            val p = Ui.dp(act, 14f)
            row.setPadding(p, Ui.dp(act, 12f), p, Ui.dp(act, 12f))
            row.isClickable = true
            row.setOnClickListener(object : View.OnClickListener {
                override fun onClick(v: View) {
                    holder[0]?.dismiss()
                    pick?.onPick(e)
                }
            })
            row.setOnLongClickListener(object : View.OnLongClickListener {
                override fun onLongClick(v: View): Boolean {
                    confirmDelete(act, e, holder[0], onChanged)
                    return true
                }
            })

            val left = Ui.column(act)
            left.layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            val title = Ui.text(act, e.title(), 15f, Ui.TEXT)
            title.typeface = Ui.SANS_MED
            left.addView(title)
            val sub = Ui.text(act, e.subtitle(), 11.5f, Ui.TEXT_DIM)
            sub.setPadding(0, Ui.dp(act, 3f), 0, 0)
            left.addView(sub)
            row.addView(left)

            val right = Ui.column(act)
            right.gravity = Gravity.END
            val whenText = Ui.text(act, History.whenText(e.lastAt), 11f, Ui.TEXT_FAINT)
            whenText.gravity = Gravity.END
            right.addView(whenText)
            if (e.count > 1) {
                val cnt = Ui.text(act, "连过 " + e.count + " 次", 10.5f, Ui.TEXT_FAINT)
                cnt.gravity = Gravity.END
                cnt.setPadding(0, Ui.dp(act, 2f), 0, 0)
                right.addView(cnt)
            }
            row.addView(right)

            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = Ui.dp(act, 6f)
            row.layoutParams = lp
            box.addView(row)
        }

        val footer = Ui.column(act)
        val clear = Ui.secondaryButton(act, "清空历史", object : View.OnClickListener {
            override fun onClick(v: View) {
                AlertDialog.Builder(act)
                    .setTitle("清空连接历史？")
                    .setMessage("只删除本机记录，不影响配对关系。")
                    .setPositiveButton("清空", object : DialogInterface.OnClickListener {
                        override fun onClick(d: DialogInterface, which: Int) {
                            History.clear(act)
                            holder[0]?.dismiss()
                            onChanged?.run()
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show()
            }
        })
        val clp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 46f))
        clear.layoutParams = clp
        footer.addView(clear)

        val hint = Ui.faint(act, "点按记录可回填参数 · 长按删除单条")
        hint.gravity = Gravity.CENTER
        hint.setPadding(0, Ui.dp(act, 10f), 0, 0)
        footer.addView(hint)

        val d = Ui.sheet(act, "最近连接", box, footer)
        holder[0] = d
        d.show()
    }

    private fun confirmDelete(act: Activity, e: History.Entry, sheet: Dialog?, onChanged: Runnable?) {
        AlertDialog.Builder(act)
            .setTitle("删除这条记录？")
            .setMessage(e.title() + "\n" + e.subtitle())
            .setPositiveButton("删除", object : DialogInterface.OnClickListener {
                override fun onClick(d: DialogInterface, which: Int) {
                    History.remove(act, e.key())
                    sheet?.dismiss()
                    onChanged?.run()
                }
            })
            .setNegativeButton("取消", null)
            .show()
    }
}
