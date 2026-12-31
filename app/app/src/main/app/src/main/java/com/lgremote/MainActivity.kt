
package com.lgremote

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import okhttp3.*
import org.json.JSONObject

class MainActivity : Activity() {

    private val client = OkHttpClient()
    private var socket: WebSocket? = null
    private var pointer: WebSocket? = null
    private var status: TextView? = null
    private var ip = "192.168.0.19"
    private val prefs by lazy {
        getSharedPreferences("lg_remote", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(20, 20, 20, 20)
            setBackgroundColor(Color.rgb(28, 32, 40))
        }

        fun button(label: String, action: () -> Unit) =
            Button(this).apply {
                text = label
                textSize = 17f
                setOnClickListener { action() }
            }

        val title = TextView(this).apply {
            text = "LG SMART REMOTE"
            textSize = 25f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val address = EditText(this).apply {
            setSingleLine()
            setText(ip)
            hint = "IP телевизора"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
        }
        root.addView(address)

        status = TextView(this).apply {
            text = "Не подключено"
            setTextColor(Color.YELLOW)
            gravity = Gravity.CENTER
            textSize = 16f
        }
        root.addView(status)

        root.addView(button("ПОДКЛЮЧИТЬ") {
            ip = address.text.toString().trim()
            connect()
        })

        val keys = listOf(
            listOf("POWER" to "POWER", "HOME" to "HOME",
                   "BACK" to "BACK"),
            listOf("CH +" to "CHANNELUP", "▲" to "UP",
                   "VOL +" to "VOLUMEUP"),
            listOf("CH −" to "CHANNELDOWN", "OK" to "ENTER",
                   "VOL −" to "VOLUMEDOWN"),
            listOf("MUTE" to "MUTE", "INPUT" to "INPUT",
                   "EXIT" to "EXIT")
        )

        keys.forEach { line ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER
            }
            line.forEach { (label, key) ->
                row.addView(button(label) { sendKey(key) },
                    LinearLayout.LayoutParams(0, 65, 1f))
            }
            root.addView(row)
        }

        val numbers = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("←", "0", "OK")
        )

        numbers.forEach { line ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER
            }
            line.forEach { number ->
                row.addView(button(number) {
                    when (number) {
                        "←" -> sendKey("BACK")
                        "OK" -> sendKey("ENTER")
                        else -> sendKey("NUM_$number")
                    }
                }, LinearLayout.LayoutParams(0, 60, 1f))
            }
            root.addView(row)
        }

        setContentView(root)
    }

    private fun connect() {
        socket?.close(1000, "Reconnect")
        pointer?.close(1000, "Reconnect")

        val request = Request.Builder()
            .url("ws://$ip:3000")
            .build()

        socket = client.newWebSocket(
            request,
            object : WebSocketListener() {

                override fun onOpen(
                    ws: WebSocket,
                    response: Response
                ) {
                    val payload = JSONObject().apply {
                        put("pairingType", "PROMPT")
                        put("manifest", JSONObject().apply {
                            put("manifestVersion", 1)
                            put("appVersion", "1.0")
                            put("signed", JSONObject().apply {
                                put("created", "20261231")
                                put("appId", "com.lgremote")
                                put("vendorId", "com.lgremote")
                            })
                            put("permissions",
                                org.json.JSONArray().apply {
                                    put("CONTROL_INPUT_TEXT")
                                    put("CONTROL_MOUSE_AND_KEYBOARD")
                                    put("READ_RUNNING_APPS")
                                })
                        })
                    }

                    val savedKey = prefs.getString("clientKey", null)
                    if (savedKey != null) {
                        payload.put("client-key", savedKey)
                    }

                    ws.send(JSONObject().apply {
                        put("type", "register")
                        put("id", "register_0")
                        put("payload", payload)
                    }.toString())
                }

                override fun onMessage(ws: WebSocket, text: String) {
                    val data = JSONObject(text)

                    if (data.optString("type") == "registered") {
                        val key = data.optJSONObject("payload")
                            ?.optString("client-key")
                        if (!key.isNullOrBlank()) {
                            prefs.edit()
                                .putString("clientKey", key).apply()
                        }

                        runOnUiThread {
                            status?.text = "Телевизор авторизован"
                        }

                        ws.send(JSONObject().apply {
                            put("type", "request")
                            put("id", "pointer")
                            put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket")
                        }.toString())
                    }

                    if (data.optString("id") == "pointer") {
                        val path = data.optJSONObject("payload")
                            ?.optString("socketPath")

                        if (!path.isNullOrBlank()) {
                            pointer = client.newWebSocket(
                                Request.Builder()
                                    .url(path)
                                    .build(),
                                object : WebSocketListener() {
                                    override fun onOpen(
                                        ws: WebSocket,
                                        response: Response
                                    ) {
                                        runOnUiThread {
                                            status?.text = "Пульт готов!"
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                override fun onFailure(
                    ws: WebSocket,
                    t: Throwable,
                    response: Response?
                ) {
                    runOnUiThread {
                        status?.text = "Ошибка: ${t.message}"
                    }
                }
            }
        )
    }

    private fun sendKey(key: String) {
        val command = if (key.startsWith("NUM_")) {
            "type:button\nname:${key.removePrefix("NUM_")}\n\n"
        } else {
            "type:button\nname:$key\n\n"
        }
        pointer?.send(command)
    }

    override fun onDestroy() {
        socket?.close(1000, "App closed")
        pointer?.close(1000, "App closed")
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}
