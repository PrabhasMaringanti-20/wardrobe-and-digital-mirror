package com.offlinewardrobe.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.offlinewardrobe.app.ui.AddViewModel
import com.offlinewardrobe.app.ui.AppRoot
import com.offlinewardrobe.app.ui.BackupViewModel
import com.offlinewardrobe.app.ui.StylistViewModel
import com.offlinewardrobe.app.ui.WardrobeTheme
import com.offlinewardrobe.app.ui.WardrobeViewModel

class MainActivity : ComponentActivity() {
    private val container get() = (application as WardrobeApp).container

    private val factory by lazy {
        viewModelFactory {
            initializer { WardrobeViewModel(container) }
            initializer { AddViewModel(container.repository, container.finder, applicationContext.contentResolver, createSavedStateHandle()) }
            initializer { BackupViewModel(container, applicationContext.contentResolver) }
            initializer { StylistViewModel(container) }
        }
    }
    private val wardrobe: WardrobeViewModel by viewModels { factory }
    private val add: AddViewModel by viewModels { factory }
    private val backup: BackupViewModel by viewModels { factory }
    private val stylist: StylistViewModel by viewModels { factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { WardrobeTheme { AppRoot(container, wardrobe, add, backup, stylist) } }
    }

    override fun onResume() {
        super.onResume()
        wardrobe.refreshDay()
    }
}
