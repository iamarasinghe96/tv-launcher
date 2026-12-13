package com.indika.homecam

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.Toast

class EditCameraActivity : Activity() {
    private var index = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit)
        index = intent.getIntExtra("index", -1)
        val cams = CameraStore.load(this)
        val cam = cams.getOrNull(index) ?: Camera(name = "Camera ${cams.size + 1}")

        val name = findViewById<EditText>(R.id.name)
        val ip = findViewById<EditText>(R.id.ip)
        val port = findViewById<EditText>(R.id.port)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.password)
        val channel = findViewById<EditText>(R.id.channel)
        val main = findViewById<RadioButton>(R.id.streamMain)
        val sub = findViewById<RadioButton>(R.id.streamSub)
        val custom = findViewById<EditText>(R.id.customUrl)
        val delete = findViewById<Button>(R.id.btnDelete)

        name.setText(cam.name); ip.setText(cam.ip); port.setText(cam.port.toString())
        user.setText(cam.user); pass.setText(cam.password); channel.setText(cam.channel.toString())
        if (cam.subStream) sub.isChecked = true else main.isChecked = true
        custom.setText(cam.customUrl)
        delete.visibility = if (index >= 0) View.VISIBLE else View.GONE

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val c = Camera(
                name.text.toString().ifBlank { "Camera" },
                ip.text.toString().trim(),
                port.text.toString().toIntOrNull() ?: 554,
                user.text.toString().trim(),
                pass.text.toString(),
                channel.text.toString().toIntOrNull() ?: 1,
                sub.isChecked,
                custom.text.toString().trim()
            )
            if (c.ip.isBlank() && c.customUrl.isBlank()) {
                Toast.makeText(this, "Enter the camera IP address", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val list = CameraStore.load(this)
            if (index >= 0 && index < list.size) list[index] = c else list.add(c)
            CameraStore.save(this, list)
            finish()
        }
        delete.setOnClickListener {
            val list = CameraStore.load(this)
            if (index in list.indices) list.removeAt(index)
            CameraStore.save(this, list)
            CameraStore.setLastIndex(this, 0)
            finish()
        }
        findViewById<Button>(R.id.btnCancel).setOnClickListener { finish() }
    }
}
