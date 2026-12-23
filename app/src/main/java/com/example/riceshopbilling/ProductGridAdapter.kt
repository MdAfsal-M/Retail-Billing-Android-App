package com.example.riceshopbilling

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * [stockLabels] maps productId -> the small stock line shown on the card
 * (for example "12 bags"). Products without a label show no stock line.
 */
class ProductGridAdapter(
    private val products: List<Product>,
    private val stockLabels: Map<Int, String> = emptyMap(),
    private val onItemClick: (Product) -> Unit
) : RecyclerView.Adapter<ProductGridAdapter.ViewHolder>() {

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvName: TextView = itemView.findViewById(R.id.tvProductName)
        val tvPrice: TextView = itemView.findViewById(R.id.tvProductPrice)
        val tvStock: TextView = itemView.findViewById(R.id.tvProductGridStock)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_product_grid, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val product = products[position]
        holder.tvName.text = product.name
        holder.tvPrice.text = "₹%.2f/kg".format(product.price)
        holder.itemView.setOnClickListener {
            onItemClick(product)
        }

        val label = stockLabels[product.id]
        if (label == null) {
            holder.tvStock.visibility = View.GONE
        } else {
            holder.tvStock.visibility = View.VISIBLE
            holder.tvStock.text = label
            holder.tvStock.setTextColor(
                if (label.startsWith("Out")) 0xFFF44336.toInt() else 0xFF666666.toInt()
            )
        }
    }

    override fun getItemCount(): Int = products.size
}