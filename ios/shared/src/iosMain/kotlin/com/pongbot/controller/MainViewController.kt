package com.pongbot.controller

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pongbot.controller.ios.IosBluetooth
import com.pongbot.controller.ios.IosPlatform
import com.pongbot.controller.ios.UserDefaultsStore
import com.pongbot.controller.ui.PongbotRoute
import com.pongbot.controller.ui.PongbotViewModel
import com.pongbot.controller.ui.theme.PongbotTheme
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIViewController

/**
 * The whole app, for the Swift host to show: MainViewControllerKt.MainViewController(). Two launch arguments, used
 * by the build's check in the simulator: -demo connects the demo robot, -connect opens the connection sheet.
 */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController = ComposeUIViewController {
    val viewModel = viewModel { PongbotViewModel(IosBluetooth(), UserDefaultsStore()) }
    val arguments = remember { NSProcessInfo.processInfo.arguments.map { it.toString() } }
    LaunchedEffect(Unit) {
        if ("-demo" in arguments) viewModel.connectDemo()
    }
    PongbotTheme {
        PongbotRoute(viewModel, IosPlatform, openConnectionSheet = "-connect" in arguments)
    }
}
