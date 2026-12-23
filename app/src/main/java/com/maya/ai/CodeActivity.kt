package com.maya.ai

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class CodeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val code = try {
            openFileInput("lastcode.txt").bufferedReader().readText()
        } catch (_: Exception) {
            "(abhi koi code nahi hai)"
        }
        val name = try {
            openFileInput("lastcode_name.txt").bufferedReader().readText()
        } catch (_: Exception) {
            "code.txt"
        }
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(24, 48, 24, 24)

        val title = TextView(this)
        title.text = name
        title.textSize = 18f
        title.setTypeface(null, Typeface.BOLD)

        val tv = TextView(this)
        tv.text = code
        tv.typeface = Typeface.MONOSPACE
        tv.textSize = 12f
        tv.setTextIsSelectable(true)
        val sv = ScrollView(this)
        sv.addView(tv)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val copy = Button(this)
        copy.text = "Copy"
        copy.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("code", code))
            Toast.makeText(this, "Copy ho gaya", Toast.LENGTH_SHORT).show()
        }
        val share = Button(this)
        share.text = "Share"
        share.setOnClickListener {
            val i = Intent(Intent.ACTION_SEND)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, code)
            startActivity(Intent.createChooser(i, "Code bhejo"))
        }
        val close = Button(this)
        close.text = "Band"
        close.setOnClickListener { finish() }
        row.addView(copy)
        row.addView(share)
        row.addView(close)

        root.addView(title)
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(row)
        setContentView(root)
    }
}
