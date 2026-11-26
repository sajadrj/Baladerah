package ir.sajadrj.jadehyar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import ir.sajadrj.jadehyar.ui.dashboard.DashboardScreen
import ir.sajadrj.jadehyar.ui.theme.JadehYarTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            JadehYarTheme {
                DashboardScreen()
            }
        }
    }
}