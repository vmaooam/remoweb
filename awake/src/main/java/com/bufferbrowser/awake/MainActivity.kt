package com.bufferbrowser.awake

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var records: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 24f; gravity = Gravity.CENTER }
        button = Button(this).apply {
            textSize = 20f
            setOnClickListener {
                Awake.set(context, !Awake.isOn(context))
                show()
            }
        }
        records = TextView(this).apply { textSize = 16f; gravity = Gravity.CENTER }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(status)
            addView(button, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 48, 0, 48) })
            addView(records)
        })
        Awake.apply(this)
        button.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() {
        val on = Awake.isOn(this)
        status.text = if (on) "켜져 있어요\nTV를 꺼도 블루투스 리모컨 신호를 기다려요. 이 화면은 닫아도 돼요."
        else "꺼져 있어요\nTV를 오래 꺼 두면 블루투스 리모컨으로 안 켜질 수 있어요."
        button.text = if (on) "끄기" else "켜기"
        records.text = Awake.records(this)
    }
}
