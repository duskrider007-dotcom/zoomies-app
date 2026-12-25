package com.example.zoomies.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import com.example.zoomies.R

/**
 * The only car screen: a navigation template whose background surface is drawn by the
 * session's [CarSurfaceHost], plus one icon-only action to reconnect the OBD adapter.
 */
class GaugeScreen(
    carContext: CarContext,
    private val onReconnect: () -> Unit
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val reconnectAction = Action.Builder()
            .setIcon(
                CarIcon.Builder(
                    IconCompat.createWithResource(carContext, R.drawable.ic_car_reconnect)
                ).build()
            )
            .setOnClickListener { onReconnect() }
            .build()
        return NavigationTemplate.Builder()
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(reconnectAction)
                    .build()
            )
            .build()
    }
}
