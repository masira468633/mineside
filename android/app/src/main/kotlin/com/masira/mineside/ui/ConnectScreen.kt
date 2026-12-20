package com.masira.mineside.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masira.mineside.ConnectionStatus
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.Transport
import com.masira.mineside.UiState
import com.masira.mineside.protocol.Protocol

@Composable
fun ConnectScreen(state: UiState, vm: MineSideViewModel) {
    var pairCode by rememberSaveable { mutableStateOf("") }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // En-tête
            Column(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    "MineSide",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "Écran secondaire Minecraft · 100 % local",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Liaison
            SectionCard("Liaison") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Transport.entries.forEach { t ->
                        val selected = state.transport == t
                        val modifier = Modifier.weight(1f)
                        if (selected) {
                            Button(
                                onClick = { vm.setTransport(t) },
                                enabled = state.status == ConnectionStatus.DISCONNECTED,
                                shape = RoundedCornerShape(12.dp),
                                modifier = modifier,
                            ) { Text(t.label) }
                        } else {
                            OutlinedButton(
                                onClick = { vm.setTransport(t) },
                                enabled = state.status == ConnectionStatus.DISCONNECTED,
                                shape = RoundedCornerShape(12.dp),
                                modifier = modifier,
                            ) { Text(t.label) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                if (state.transport == Transport.USB) {
                    Text(
                        "Liaison par câble USB (adb reverse) : le téléphone joint le PC via 127.0.0.1:${Protocol.DEFAULT_PORT}, sans passer par le Wi-Fi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "1. Débogage USB activé, téléphone branché au PC\n2. Sur le PC : lance tools\\usb-connect.ps1\n3. Minecraft lancé avec le mod MineSide",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    InfoRow("Adresse", "127.0.0.1:${Protocol.DEFAULT_PORT}", mono = true)
                } else {
                    val wifiOk = remember(state.transport) { vm.wifiConnected() }
                    OutlinedTextField(
                        value = state.host,
                        onValueChange = vm::setHost,
                        label = { Text("Adresse IP du PC") },
                        placeholder = { Text("192.168.1.20") },
                        singleLine = true,
                        enabled = state.status == ConnectionStatus.DISCONNECTED,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Même réseau Wi-Fi que le PC. L'adresse s'affiche dans Minecraft avec /mineside status.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!wifiOk) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Wi-Fi inactif sur ce téléphone : active-le ou utilise la liaison USB.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                InfoRow(
                    "Appareil",
                    if (state.paired) "${state.deviceName} (appairé)" else "${state.deviceName} (non appairé)",
                )
            }

            // Messages
            state.error?.let { Banner(it, error = true) }
            state.notice?.let { Banner(it, error = false) }

            // Zone d'action selon l'état
            when (state.status) {
                ConnectionStatus.CONNECTING -> {
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.width(14.dp))
                            Text("Connexion au PC…", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = vm::disconnect) { Text("Annuler") }
                    }
                }

                ConnectionStatus.AWAITING_PAIR_CODE -> {
                    SectionCard("Appairage") {
                        Text(
                            "Sur le PC, dans Minecraft, tape /mineside pair. Recopie ici le code à 6 chiffres affiché dans le chat (valable 2 minutes).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { raw -> pairCode = raw.filter { it.isDigit() }.take(6) },
                            label = { Text("Code d'appairage") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.headlineSmall.copy(
                                textAlign = TextAlign.Center,
                                letterSpacing = 10.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { vm.submitPairCode(pairCode) },
                            enabled = pairCode.length == 6,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Appairer cet appareil") }
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = { pairCode = ""; vm.cancelPairing() },
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        ) { Text("Annuler") }
                    }
                }

                ConnectionStatus.DISCONNECTED, ConnectionStatus.CONNECTED -> {
                    Button(
                        onClick = vm::connect,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Text("Se connecter", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }

            // Options appairage
            if (state.paired && state.status == ConnectionStatus.DISCONNECTED) {
                OutlinedButton(
                    onClick = vm::forgetPairing,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Oublier cet appareil") }
            }

            // Journal
            if (state.logs.isNotEmpty()) {
                SectionCard("Journal") {
                    state.logs.takeLast(8).reversed().forEach { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }

            Text(
                "Aucun compte, aucun serveur externe, aucune télémétrie. Certificat TLS épinglé sur cet appareil.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
            )
        }
    }
}
