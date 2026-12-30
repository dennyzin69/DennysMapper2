package br.com.dennysmapper.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** O Android abre esta tela ao conectar o controle; ela só traz o app para a frente. */
class UsbActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
