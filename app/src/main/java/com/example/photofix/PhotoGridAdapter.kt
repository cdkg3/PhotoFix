package com.example.photofix

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView

/** 批量概览网格：每张显示当前步骤缩略图 + 序号 + 修改角标。 */
class PhotoGridAdapter(
    private val context: Context,
    private val works: List<PhotoWork>,
    private val onClick: (Int) -> Unit
) : BaseAdapter() {

    override fun getCount() = works.size
    override fun getItem(position: Int): PhotoWork = works[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view: View
        val holder: Holder
        if (convertView == null) {
            view = View.inflate(context, R.layout.grid_photo_item, null)
            holder = Holder(
                view.findViewById(R.id.gridThumb),
                view.findViewById(R.id.gridIndex),
                view.findViewById(R.id.gridBadge),
                view.findViewById(R.id.gridStatus)
            )
            view.tag = holder
        } else {
            view = convertView
            holder = view.tag as Holder
        }

        val w = works[position]
        holder.thumb.setImageBitmap(w.thumb)
        holder.index.text = "${position + 1}"
        val badge = w.editedBadge()
        if (w.error != null) {
            holder.badge.text = "失败"
            holder.badge.setBackgroundColor(Color.parseColor("#C0392B"))
            holder.badge.visibility = View.VISIBLE
        } else if (badge.isNotEmpty()) {
            holder.badge.text = badge
            holder.badge.setBackgroundColor(Color.parseColor("#E0A458"))
            holder.badge.visibility = View.VISIBLE
        } else {
            holder.badge.visibility = View.GONE
        }
        holder.status.text = w.error ?: ""
        view.setOnClickListener { onClick(position); }
        return view
    }

    private data class Holder(
        val thumb: ImageView,
        val index: TextView,
        val badge: TextView,
        val status: TextView
    )
}
