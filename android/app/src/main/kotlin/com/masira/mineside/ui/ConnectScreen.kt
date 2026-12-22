package com.masira.mineside.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.masira.mineside.ConnectionStatus
import com.masira.mineside.R
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.Transport
import com.masira.mineside.UiState
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.ui.mc.McBanner
import com.masira.mineside.ui.mc.McButton
import com.masira.mineside.ui.mc.McColors
import com.masira.mineside.ui.mc.McIndeterminateBar
import com.masira.mineside.ui.mc.McInfoRow
import com.masira.mineside.ui.mc.McPanel
import com.masira.mineside.ui.mc.McText
import com.masira.mineside.ui.mc.McTextField
import java.util.Locale

@Composable
fun ConnectScreen(state: UiState, vm: MineSideViewModel) {
    var pairCode by rememberSaveable { mutableStateOf("") }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(McColors.Background)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.logo_mark),
                    contentDescription = null,
                    modifier = Modifier.size(46.dp),
                )
                Column {
                    McText("MINESIDE", px = 3.0f, color = McColors.Gold)
                    McText("Écran secondaire Minecraft - 100 % local", px = 1.25f, color = McColors.TextDim)
                }
            }

            McPanel(title = "LIAISON", modifier = Modifier.fillMaxWidth(), titlePx = 1.5f) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Transport.entries.forEach { t ->
                        val selected = state.transport == t
                        McButton(
                            text = t.label.uppercase(Locale.ROOT),
                            onClick = { vm.setTransport(t) },
                            enabled = state.status == ConnectionStatus.DISCONNECTED,
                            active = selected,
                            modifier = Modifier.weight(1f),
                            height = 28.dp,
                            fontPx = 1.35f,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                if (state.transport == Transport.USB) {
                    McText(
                        "Liaison par câble USB (adb reverse) : le téléphone joint le PC via 127.0.0.1:${Protocol.DEFAULT_PORT}, sans passer par le Wi-Fi.",
                        px = 1.15f,
                        color = McColors.TextDim,
                        maxWidthDp = 720f,
                    )
                    Spacer(Modifier.height(4.dp))
                    McText("1. Débogage USB activé, téléphone branché au PC", px = 1.2f)
                    McText("2. Sur le PC : lance tools\\usb-connect.ps1", px = 1.2f)
                    McText("3. Minecraft lancé avec le mod MineSide", px = 1.2f)
                    Spacer(Modifier.height(4.dp))
                    McInfoRow("ADRESSE", "127.0.0.1:${Protocol.DEFAULT_PORT}")
                } else {
                    val wifiOk = remember(state.transport) { vm.wifiConnected() }
                    McText("ADRESSE IP DU PC", px = 1.1f, color = McColors.Yellow)
                    Spacer(Modifier.height(3.dp))
                    McTextField(
                        value = state.host,
                        onValueChange = vm::setHost,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = "192.168.1.20",
                        enabled = state.status == ConnectionStatus.DISCONNECTED,
                        px = 1.5f,
                        keyboardType = KeyboardType.Uri,
                    )
                    Spacer(Modifier.height(4.dp))
                    McText(
                        "Même réseau Wi-Fi que le PC. L'adresse s'affiche dans Minecraft avec /mineside status.",
                        px = 1.15f,
                        color = McColors.TextDim,
                        maxWidthDp = 720f,
                    )
                    if (!wifiOk) {
                        Spacer(Modifier.height(3.dp))
                        McText(
                            "Wi-Fi inactif sur ce téléphone : active-le ou utilise la liaison USB.",
                            px = 1.15f,
                            color = McColors.Yellow,
                            maxWidthDp = 720f,
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                McInfoRow(
                    "APPAREIL",
                    if (state.paired) "${state.deviceName} (appairé)" else "${state.deviceName} (non appairé)",
                )
            }

            state.error?.let { McBanner(it, error = true) }
            state.notice?.let { McBanner(it, error = false) }

            when (state.status) {
                ConnectionStatus.CONNECTING -> {
                    McPanel(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            McIndeterminateBar(Modifier.width(180.dp), height = 8.dp)
                            Spacer(Modifier.width(10.dp))
                            McText("CONNEXION AU PC...", px = 1.45f)
                        }
                        Spacer(Modifier.height(8.dp))
                        McButton("ANNULER", vm::disconnect, height = 26.dp, fontPx = 1.2f)
                    }
                }

                ConnectionStatus.AWAITING_PAIR_CODE -> {
                    McPanel(title = "APPAIRAGE", modifier = Modifier.fillMaxWidth(), titlePx = 1.5f) {
                        McText(
                            "Sur le PC, dans Minecraft, tape /mineside pair. Recopie ici le code à 6 chiffres affiché dans le chat (valable 2 minutes).",
                            px = 1.2f,
                            color = McColors.TextDim,
                            maxWidthDp = 720f,
                        )
                        Spacer(Modifier.height(6.dp))
                        McTextField(
                            value = pairCode,
                            onValueChange = { raw -> pairCode = raw.filter { it.isDigit() }.take(6) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = "000000",
                            center = true,
                            px = 2.6f,
                            keyboardType = KeyboardType.Number,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            McButton(
                                text = "APPAIRER CET APPAREIL",
                                onClick = { vm.submitPairCode(pairCode) },
                                enabled = pairCode.length == 6,
                                modifier = Modifier.weight(1f),
                                height = 30.dp,
                                fontPx = 1.4f,
                            )
                            McButton(
                                text = "ANNULER",
                                onClick = {
                                    pairCode = ""
                                    vm.cancelPairing()
                                },
                                height = 30.dp,
                                fontPx = 1.2f,
                            )
                        }
                    }
                }

                ConnectionStatus.DISCONNECTED, ConnectionStatus.CONNECTED -> {
                    McButton(
                        text = "SE CONNECTER",
                        onClick = vm::connect,
                        modifier = Modifier.fillMaxWidth(),
                        height = 34.dp,
                        fontPx = 1.7f,
                    )
                }
            }

            if (state.paired && state.status == ConnectionStatus.DISCONNECTED) {
                McButton(
                    text = "OUBLIER CET APPAREIL",
                    onClick = vm::forgetPairing,
                    modifier = Modifier.fillMaxWidth(),
                    height = 26.dp,
                    fontPx = 1.2f,
                )
            }

            if (state.logs.isNotEmpty()) {
                McPanel(title = "JOURNAL", modifier = Modifier.fillMaxWidth(), titlePx = 1.35f) {
                    state.logs.takeLast(8).reversed().forEach { line ->
                        McText(line, px = 1.0f, color = McColors.TextDim)
                    }
                }
            }

            McText(
                "Aucun compte, aucun serveur externe, aucune télémétrie. Certificat TLS épinglé sur cet appareil.",
                px = 1.0f,
                color = McColors.TextDim,
                maxWidthDp = 720f,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
