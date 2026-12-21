package com.pongbot.controller

import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pongbot.controller.ios.IosBluetooth
import com.pongbot.controller.ios.IosPlatform
import com.pongbot.controller.ios.UserDefaultsStore
import com.pongbot.controller.ui.PongbotRoute
import com.pongbot.controller.ui.PongbotViewModel
import com.pongbot.controller.ui.theme.PongbotTheme
import platform.UIKit.UIViewController

/** The whole app, for the Swift host to show: MainViewControllerKt.MainViewController(). */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController = ComposeUIViewController {
    val viewModel = viewModel { PongbotViewModel(IosBluetooth(), UserDefaultsStore()) }
    PongbotTheme {
        PongbotRoute(viewModel, IosPlatform)
    }
}
