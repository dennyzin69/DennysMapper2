package br.com.dennysmapper.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import br.com.dennysmapper.app.ui.AppColors
import br.com.dennysmapper.app.ui.AppShell

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    private val crashLog get() = (application as App).crashLog

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val failure = crashLog.pending()
        if (failure != null) return showFailure(failure)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        // A SDK da DJI usa a localização do aparelho; sem ela o planejamento continua funcionando.
        if (savedInstanceState == null) permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        setContent { MaterialTheme(colorScheme = AppColors) { AppShell() } }
    }

    /** Sair do app logo após abrir é normal e não conta como falha. */
    override fun onStop() {
        super.onStop()
        crashLog.markStarted()
    }

    /** Usa telas básicas do Android, para funcionar mesmo que o problema esteja na interface do app. */
    private fun showFailure(text: String) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad * 3, pad, pad * 3) }
        column.addView(TextView(this).apply { textSize = 20f; this.text = "O app fechou por causa de um erro" })
        column.addView(TextView(this).apply { textSize = 15f; this.text = "Copie o texto abaixo e envie ao Claude para corrigir." })
        column.addView(Button(this).apply {
            this.text = "Copiar erro"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Erro do Dennys Mapper", text))
                this.text = "Copiado"
            }
        })
        column.addView(Button(this).apply { this.text = "Continuar"; setOnClickListener { crashLog.clear(); recreate() } })
        column.addView(TextView(this).apply { textSize = 12f; setTextIsSelectable(true); this.text = text })
        setContentView(ScrollView(this).apply { addView(column) })
    }
}
