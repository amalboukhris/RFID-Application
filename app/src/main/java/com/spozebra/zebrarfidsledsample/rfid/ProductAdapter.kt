package com.spozebra.zebrarfidsledsample.rfid

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.spozebra.zebrarfidsledsample.R

class ProductAdapter(
    context: Context,
    private val products: List<Product>
) : ArrayAdapter<Product>(context, 0, products) {

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context)
            .inflate(R.layout.item_product, parent, false)

        val product = products[position]

        val imageView = view.findViewById<ImageView>(R.id.ivProductImage)
        val tvName = view.findViewById<TextView>(R.id.tvName)
        val tvEpc = view.findViewById<TextView>(R.id.tvEpc)
        val tvReference = view.findViewById<TextView>(R.id.tvReference)
        val tvPrice = view.findViewById<TextView>(R.id.tvPrice)
        val tvTax = view.findViewById<TextView>(R.id.tvTax)

        tvName.text = product.name
        tvEpc.text = "EPC: ${product.epc}"
        tvReference.text = "Réf: ${product.reference}"
        tvPrice.text = "${"%.2f".format(product.price)} DT" // Changé de € à DT
        tvTax.text = "TVA: ${"%.2f".format(product.taxRate)}%"

        if (product.imageUrl.isNotEmpty() && product.imageUrl != "null") {
            Glide.with(context)
                .load(product.imageUrl)
                .placeholder(R.drawable.img)
                .error(R.drawable.img)
                .into(imageView)
        } else {
            imageView.setImageResource(R.drawable.img)
        }

        return view
    }
}