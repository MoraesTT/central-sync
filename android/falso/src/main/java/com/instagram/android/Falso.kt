package com.instagram.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Tela inicial com uma faixa pequena de mesmo id: não pode ser barrada. */
class Falso : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true
            addView(TextView(context).apply { text = "Feed falso"; textSize = 30f })
            addView(FrameLayout(context).apply { id = R.id.clips_viewer_view_pager; addView(TextView(context).apply { text = "faixa pequena" }) }, LinearLayout.LayoutParams(-1, 400))
            addView(Button(context).apply { text = "ABRIR REELS"; setOnClickListener { startActivity(Intent(context, Reels::class.java)) } })
        })
    }
}

class Reels : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(FrameLayout(this).apply { id = R.id.clips_viewer_view_pager; addView(TextView(context).apply { text = "Video infinito"; textSize = 40f }) })
    }
}
