package com.indika.homecam

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.view.View
import android.widget.TextView

class SettingsActivity : Activity() {
    private lateinit var list: ListView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        list = findViewById(R.id.cameraList)
        empty = findViewById(R.id.emptyText)
        findViewById<Button>(R.id.btnAdd).setOnClickListener {
            startActivity(Intent(this, EditCameraActivity::class.java))
        }
        findViewById<Button>(R.id.btnDone).setOnClickListener { finish() }
        list.setOnItemClickListener { _, _, pos, _ ->
            startActivity(Intent(this, EditCameraActivity::class.java).putExtra("index", pos))
        }
    }

    override fun onResume() {
        super.onResume()
        val cams = CameraStore.load(this)
        list.adapter = ArrayAdapter(this, R.layout.item_camera,
            cams.map { "${it.name}  —  ${if (it.customUrl.isNotBlank()) "custom URL" else "${it.ip} ch${it.channel}"}" })
        empty.visibility = if (cams.isEmpty()) View.VISIBLE else View.GONE
        if (cams.isEmpty()) findViewById<Button>(R.id.btnAdd).requestFocus()
    }
}
