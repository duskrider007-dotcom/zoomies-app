package com.example.zoomies.data.diagnostics

import com.example.zoomies.data.model.DtcCode
import com.example.zoomies.data.model.DtcSeverity

object DtcDatabase {

    private val dtcMap = mapOf(
        "P0171" to DtcCode(
            code = "P0171",
            title = "System Too Lean (Bank 1)",
            system = "Powertrain - Fuel & Air Metering",
            description = "The engine control module has detected that the fuel/air mixture is too lean (too much air or too little fuel) on cylinder Bank 1.",
            possibleCauses = listOf(
                "Vacuum leak downstream of the MAF sensor",
                "Dirty or contaminated Mass Air Flow (MAF) sensor",
                "Weak fuel pump or clogged fuel filter",
                "Leaking intake manifold gasket",
                "Faulty upstream Oxygen / Air-Fuel sensor"
            ),
            severity = DtcSeverity.MODERATE
        ),
        "P0172" to DtcCode(
            code = "P0172",
            title = "System Too Rich (Bank 1)",
            system = "Powertrain - Fuel & Air Metering",
            description = "The engine control module has detected that the fuel/air mixture is too rich (too much fuel or too little air) on cylinder Bank 1.",
            possibleCauses = listOf(
                "Leaking fuel injector",
                "Faulty fuel pressure regulator",
                "Restricted air intake or dirty air filter",
                "Faulty Engine Coolant Temperature sensor reading cold",
                "Faulty EVAP purge valve stuck open"
            ),
            severity = DtcSeverity.MODERATE
        ),
        "P0300" to DtcCode(
            code = "P0300",
            title = "Random/Multiple Cylinder Misfire Detected",
            system = "Powertrain - Ignition System",
            description = "One or more cylinders are failing to ignite properly, causing engine hesitation, rough idle, and unburned fuel entering the exhaust.",
            possibleCauses = listOf(
                "Worn spark plugs or ignition coils",
                "Low fuel pressure or dirty fuel injectors",
                "Intake manifold vacuum leak",
                "Low engine compression",
                "Faulty crankshaft or camshaft position sensor"
            ),
            severity = DtcSeverity.CRITICAL
        ),
        "P0301" to DtcCode(
            code = "P0301",
            title = "Cylinder 1 Misfire Detected",
            system = "Powertrain - Ignition System",
            description = "Cylinder #1 has experienced repeated combustion misfires.",
            possibleCauses = listOf("Fouled Cylinder 1 spark plug", "Failed Cylinder 1 ignition coil pack", "Cylinder 1 fuel injector failure", "Low compression on Cylinder 1"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0302" to DtcCode(
            code = "P0302",
            title = "Cylinder 2 Misfire Detected",
            system = "Powertrain - Ignition System",
            description = "Cylinder #2 has experienced repeated combustion misfires.",
            possibleCauses = listOf("Fouled Cylinder 2 spark plug", "Failed Cylinder 2 ignition coil pack", "Cylinder 2 fuel injector failure", "Low compression on Cylinder 2"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0303" to DtcCode(
            code = "P0303",
            title = "Cylinder 3 Misfire Detected",
            system = "Powertrain - Ignition System",
            description = "Cylinder #3 has experienced repeated combustion misfires.",
            possibleCauses = listOf("Fouled Cylinder 3 spark plug", "Failed Cylinder 3 ignition coil pack", "Cylinder 3 fuel injector failure", "Low compression on Cylinder 3"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0304" to DtcCode(
            code = "P0304",
            title = "Cylinder 4 Misfire Detected",
            system = "Powertrain - Ignition System",
            description = "Cylinder #4 has experienced repeated combustion misfires.",
            possibleCauses = listOf("Fouled Cylinder 4 spark plug", "Failed Cylinder 4 ignition coil pack", "Cylinder 4 fuel injector failure", "Low compression on Cylinder 4"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0420" to DtcCode(
            code = "P0420",
            title = "Catalyst System Efficiency Below Threshold (Bank 1)",
            system = "Powertrain - Emissions Control",
            description = "The catalytic converter oxygen storage capacity on Bank 1 is degraded below acceptable emissions limits.",
            possibleCauses = listOf(
                "Degraded catalytic converter substrate",
                "Exhaust leak before or near catalytic converter",
                "Downstream heated oxygen sensor (O2S) failure",
                "Engine oil or coolant burning poisoning the catalyst"
            ),
            severity = DtcSeverity.MODERATE
        ),
        "P0101" to DtcCode(
            code = "P0101",
            title = "Mass Air Flow (MAF) Circuit Range/Performance",
            system = "Powertrain - Fuel & Air",
            description = "The MAF sensor voltage signal is out of expected range for current throttle and engine RPM.",
            possibleCauses = listOf("Dirty MAF sensor wire", "Air intake duct loose or cracked", "Faulty MAF sensor"),
            severity = DtcSeverity.MODERATE
        ),
        "P0113" to DtcCode(
            code = "P0113",
            title = "Intake Air Temperature (IAT) Sensor Circuit High",
            system = "Powertrain - Electrical",
            description = "The IAT sensor circuit is reading high voltage (open circuit or disconnected).",
            possibleCauses = listOf("Disconnected IAT connector", "Damaged harness wiring", "Failed IAT sensor"),
            severity = DtcSeverity.MINOR
        ),
        "P0128" to DtcCode(
            code = "P0128",
            title = "Coolant Thermostat (Coolant Temp Below Regulating Temp)",
            system = "Powertrain - Cooling System",
            description = "The engine is taking too long to reach operating temperature, often keeping the engine in rich warm-up open loop.",
            possibleCauses = listOf("Thermostat stuck open", "Faulty engine coolant temperature sensor", "Low coolant level"),
            severity = DtcSeverity.MODERATE
        ),
        "P0442" to DtcCode(
            code = "P0442",
            title = "Evaporative Emission Control System Small Leak",
            system = "Emissions - EVAP System",
            description = "A small fuel vapor leak has been detected in the EVAP fuel tank pressurization system.",
            possibleCauses = listOf("Loose or worn fuel gas cap seal", "Cracked EVAP vapor hose", "Leaking purge valve"),
            severity = DtcSeverity.MINOR
        ),
        "P0500" to DtcCode(
            code = "P0500",
            title = "Vehicle Speed Sensor Malfunction",
            system = "Powertrain - Vehicle Speed Control",
            description = "Loss of signal from the vehicle speed sensor (VSS).",
            possibleCauses = listOf("Faulty VSS sensor", "Corroded wiring harness", "Instrument cluster communication issue"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0421" to DtcCode(
            code = "P0421",
            title = "Warm Up Catalyst Efficiency Below Threshold (Bank 1)",
            system = "Powertrain - Skyactiv Emissions",
            description = "Catalytic converter warm-up efficiency on the Skyactiv 4-2-1 exhaust manifold is below acceptable threshold.",
            possibleCauses = listOf("Degraded warm-up catalytic converter", "Exhaust manifold leak at donut gasket", "Downstream O2 sensor drift"),
            severity = DtcSeverity.MODERATE
        ),
        "P2096" to DtcCode(
            code = "P2096",
            title = "Post Catalyst Fuel Trim System Too Lean (Bank 1)",
            system = "Powertrain - Fuel & Air Metering",
            description = "Downstream post-catalytic O2 sensor indicates fuel mixture is leaning out beyond closed-loop trim limits.",
            possibleCauses = listOf("Exhaust leak post-collector", "Faulty Bank 1 Sensor 2 oxygen sensor", "Vacuum leak", "Contaminated fuel"),
            severity = DtcSeverity.MODERATE
        ),
        "P0011" to DtcCode(
            code = "P0011",
            title = "Intake Camshaft Position - Timing Over-Advanced (Bank 1)",
            system = "Powertrain - Skyactiv Dual S-VT",
            description = "The Skyactiv electric variable valve timing (S-VT) motor or hydraulic intake camshaft phaser has advanced past commanded position.",
            possibleCauses = listOf("Low engine oil pressure / degraded 0W-20 oil", "VVT oil control solenoid stuck", "Electric S-VT actuator issue"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0012" to DtcCode(
            code = "P0012",
            title = "Intake Camshaft Position - Timing Over-Retarded (Bank 1)",
            system = "Powertrain - Skyactiv Dual S-VT",
            description = "The intake camshaft timing is retarded compared to the PCM map, causing reduced low-end torque and efficiency.",
            possibleCauses = listOf("Sludge in VVT oil passages", "S-VT intake camshaft motor failure", "Camshaft position sensor misalignment"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0325" to DtcCode(
            code = "P0325",
            title = "Knock Sensor 1 Circuit Malfunction (Bank 1)",
            system = "Powertrain - Ignition & Knock Detection",
            description = "The Skyactiv PCM detected an open or short in the piezoelectric knock sensor circuit.",
            possibleCauses = listOf("Faulty knock sensor on cylinder block", "Damaged harness wiring under intake manifold", "Loose knock sensor mounting bolt"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0328" to DtcCode(
            code = "P0328",
            title = "Knock Sensor 1 Circuit High Input",
            system = "Powertrain - Ignition & Knock Detection",
            description = "Knock sensor circuit voltage exceeded threshold, causing ECU to default to aggressive ignition retard to prevent engine damage.",
            possibleCauses = listOf("Short to voltage in knock sensor circuit", "Internal knock sensor failure", "PCM connector corrosion"),
            severity = DtcSeverity.CRITICAL
        ),
        "P0087" to DtcCode(
            code = "P0087",
            title = "Fuel Rail/System Pressure - Too Low",
            system = "Powertrain - Skyactiv High-Pressure Direct Injection",
            description = "High-pressure direct injection rail pressure is below target (normal Skyactiv HPFP operates between 30 and 200 bar / 435 to 2900 psi).",
            possibleCauses = listOf("Direct injection high-pressure fuel pump (HPFP) cam follower wear", "In-tank fuel lift pump weak", "Clogged fuel pressure spill valve"),
            severity = DtcSeverity.CRITICAL
        ),
        "P050A" to DtcCode(
            code = "P050A",
            title = "Cold Start Idle Air Control System Performance",
            system = "Powertrain - Skyactiv Cold Start Catalyst Warmup",
            description = "Engine idle speed during Skyactiv Accelerated Warm-up System (AWS) is outside expected high-idle target.",
            possibleCauses = listOf("Carbon buildup on electronic throttle body (ETB)", "Intake manifold vacuum leak", "Dirty MAF sensor"),
            severity = DtcSeverity.MODERATE
        ),
        "P013A" to DtcCode(
            code = "P013A",
            title = "O2 Sensor Slow Response - Rich to Lean (Bank 1 Sensor 2)",
            system = "Emissions - Exhaust Sensors",
            description = "Secondary heated oxygen sensor response time is sluggish when transitioning from rich to lean fuel mixtures.",
            possibleCauses = listOf("Aged or sulfur-poisoned O2 sensor", "Exhaust pinhole leak", "Wiring resistance"),
            severity = DtcSeverity.MINOR
        )
    )

    fun lookup(code: String): DtcCode {
        val upper = code.uppercase().trim()
        return dtcMap[upper] ?: DtcCode(
            code = upper,
            title = "Diagnostic Trouble Code $upper",
            system = when {
                upper.startsWith("P") -> "Powertrain"
                upper.startsWith("C") -> "Chassis"
                upper.startsWith("B") -> "Body"
                upper.startsWith("U") -> "Network / Bus"
                else -> "General Vehicle"
            },
            description = "Diagnostic fault code detected by the vehicle on-board diagnostic system.",
            possibleCauses = listOf("Sensor circuit anomaly", "Wiring harness condition", "Component out of calibration"),
            severity = DtcSeverity.MODERATE
        )
    }
}

