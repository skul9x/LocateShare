package com.skul9x.locateshare.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.skul9x.locateshare.R
import com.skul9x.locateshare.network.FavoriteLocation

class FavoriteAdapter(
    private var items: MutableList<FavoriteLocation> = mutableListOf(),
    private val onStarClick: (FavoriteLocation) -> Unit,
    private val onEditClick: (FavoriteLocation) -> Unit,
    private val onDeleteClick: (FavoriteLocation) -> Unit
) : RecyclerView.Adapter<FavoriteAdapter.ViewHolder>() {

    private var actionsEnabled: Boolean = true

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tvFavName)
        val tvUrl: TextView = view.findViewById(R.id.tvFavUrl)
        val btnStar: ImageButton = view.findViewById(R.id.btnStar)
        val btnEdit: ImageButton = view.findViewById(R.id.btnEdit)
        val btnDelete: ImageButton = view.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_favorite, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val context = holder.itemView.context

        holder.tvName.text = item.name
        holder.tvUrl.text = item.url

        if (item.isStarred) {
            holder.btnStar.setImageResource(android.R.drawable.btn_star_big_on)
            holder.tvName.setTextColor(ContextCompat.getColor(context, R.color.bus_amber))
        } else {
            holder.btnStar.setImageResource(android.R.drawable.btn_star_big_off)
            holder.tvName.setTextColor(ContextCompat.getColor(context, R.color.amoled_text_primary))
        }

        val alpha = if (actionsEnabled) 1f else 0.45f
        holder.btnStar.isEnabled = actionsEnabled
        holder.btnEdit.isEnabled = actionsEnabled
        holder.btnDelete.isEnabled = actionsEnabled
        holder.btnStar.alpha = alpha
        holder.btnEdit.alpha = alpha
        holder.btnDelete.alpha = alpha

        holder.btnStar.setOnClickListener { onStarClick(item) }
        holder.btnEdit.setOnClickListener { onEditClick(item) }
        holder.btnDelete.setOnClickListener { onDeleteClick(item) }
    }

    override fun getItemCount() = items.size

    fun setActionsEnabled(enabled: Boolean) {
        if (actionsEnabled == enabled) return
        actionsEnabled = enabled
        notifyDataSetChanged()
    }

    fun updateList(newItems: List<FavoriteLocation>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }
}
