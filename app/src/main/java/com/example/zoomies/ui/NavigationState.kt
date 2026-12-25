package com.example.zoomies.ui

import androidx.compose.runtime.saveable.Saver
import com.example.zoomies.ui.components.SwitchbackScreen

/**
 * Back stack persistence for the Switchback navigation.
 *
 * The stack is saved as screen names so it survives rotation, a dark-mode recreation and
 * process death; unknown names are dropped rather than crashing on restore.
 */
fun screenNames(stack: List<SwitchbackScreen>): ArrayList<String> =
    ArrayList(stack.map { it.name })

fun screensFromNames(names: List<String>): List<SwitchbackScreen> =
    names.mapNotNull { name -> SwitchbackScreen.entries.firstOrNull { it.name == name } }
        .ifEmpty { listOf(SwitchbackScreen.HOME) }

val SwitchbackBackStackSaver: Saver<List<SwitchbackScreen>, ArrayList<String>> = Saver(
    save = { stack -> screenNames(stack) },
    restore = { names -> screensFromNames(names) }
)
