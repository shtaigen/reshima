package io.github.shtaigen.shoppinglist

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import dagger.hilt.android.AndroidEntryPoint
import io.github.shtaigen.shoppinglist.ui.navigation.AppNavigation
import io.github.shtaigen.shoppinglist.ui.theme.ReshimaTheme

/**
 * The single activity (ADR-012). It extends [AppCompatActivity] because the per-app language API
 * `AppCompatDelegate.setApplicationLocales` requires it with Compose (ADR-013).
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ReshimaTheme {
                AppNavigation()
            }
        }
    }
}
