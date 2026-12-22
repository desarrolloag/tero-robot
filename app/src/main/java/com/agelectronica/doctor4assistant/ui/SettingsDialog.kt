package com.agelectronica.doctor4assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.agelectronica.doctor4assistant.data.local.config.AiConfig
import com.agelectronica.doctor4assistant.data.local.config.DeviceSecrets
import com.agelectronica.doctor4assistant.data.local.config.SucursalConfig

@Composable
fun SettingsDialog(
    secrets: DeviceSecrets,
    locked: Boolean,
    onExit: () -> Unit,
    aiConfig: AiConfig,
    sucursalConfig: SucursalConfig,
    sttAvailable: Boolean,
    indexedCount: Int,
    onDismiss: () -> Unit,
    onSelectModel: (String) -> Unit,
    onToggleContinuous: (Boolean) -> Unit,
    onSaveSucursal: (SucursalConfig) -> Unit,
    onResetSucursal: () -> Unit
) {
    var initial by remember { mutableStateOf(!secrets.configured) }
    var confirmation by remember { mutableStateOf("") }
    var customKey by remember { mutableStateOf(secrets.hasOverride) }
    var editingKey by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var unlocked by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf(false) }

    var nombre by remember(sucursalConfig) { mutableStateOf(sucursalConfig.nombreSucursal) }
    var direccion by remember(sucursalConfig) { mutableStateOf(sucursalConfig.direccion) }
    var horario by remember(sucursalConfig) { mutableStateOf(sucursalConfig.horario) }
    var telefono by remember(sucursalConfig) { mutableStateOf(sucursalConfig.telefono) }
    var whatsapp by remember(sucursalConfig) { mutableStateOf(sucursalConfig.whatsapp) }

    LaunchedEffect(unlocked) {
        if (unlocked) {
            kotlinx.coroutines.delay(120_000)
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (unlocked) "Panel Técnico · DOCTOR4-ROBOT" else "Acceso Técnico",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (!unlocked) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (initial) "Instalación: crea un PIN de 6 a 12 dígitos" else "Ingresa el PIN de administrador")
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = {
                            pinInput = it
                            pinError = false
                        },
                        label = { Text("PIN") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword
                        ),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        isError = pinError
                    )
                    if (initial) SecretField("Confirma el PIN", confirmation) { confirmation = it }
                    if (pinError) {
                        Text("PIN no válido o acceso temporalmente bloqueado", color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Diagnóstico local", fontWeight = FontWeight.Bold)
                    Text("• Productos indexados (FTS5): $indexedCount")
                    Text("• STT nativo Google (es-MX): ${if (sttAvailable) "Disponible" else "No disponible en esta ROM (usar teclado)"}")

                    Text(if (locked) "Kiosco bloqueado" else "Atención: kiosco sin bloqueo administrativo")
                    Button(onClick = onExit) { Text("Salir del kiosco") }
                    SecretField("Nuevo PIN (6 a 12 dígitos)", pinInput) { pinInput = it }
                    SecretField("Confirma el PIN", confirmation) { confirmation = it }
                    Button(onClick = {
                        notice = if (pinInput == confirmation && secrets.setPin(pinInput)) "PIN actualizado" else "Verifica ambos campos"
                        pinInput = ""
                        confirmation = ""
                    }) { Text("Cambiar PIN") }
                    val configuredKey = customKey || secrets.hasEmbeddedKey
                    Text(when {
                        customKey -> "Clave del panel en uso"
                        secrets.hasEmbeddedKey -> "Clave integrada en la app"
                        else -> "Clave de NVIDIA sin configurar"
                    })
                    if (configuredKey && !editingKey) {
                        TextButton(onClick = { editingKey = true }) { Text("Sustituir clave") }
                    } else {
                        SecretField("Nueva clave de NVIDIA", key) { key = it }
                        Button(onClick = {
                            if (secrets.setApiKey(key.trim())) {
                                customKey = true
                                editingKey = false
                                notice = "Clave actualizada"
                            } else notice = "Clave no válida"
                            key = ""
                        }) { Text("Guardar clave") }
                    }
                    Text(notice)
                    HorizontalDivider()
                    Text("Modelo NVIDIA NIM activo", fontWeight = FontWeight.Bold)
                    aiConfig.availableModels.forEach { model ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            RadioButton(
                                selected = model == aiConfig.activeModel,
                                onClick = { onSelectModel(model) }
                            )
                            Text(
                                text = model,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(top = 12.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Escucha continua automática", modifier = Modifier.weight(1f))
                        Switch(
                            checked = aiConfig.continuousListeningDefault,
                            onCheckedChange = onToggleContinuous
                        )
                    }

                    HorizontalDivider()
                    Text("Datos editables de sucursal", fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = nombre, onValueChange = { nombre = it }, label = { Text("Nombre sucursal") }, singleLine = true)
                    OutlinedTextField(value = direccion, onValueChange = { direccion = it }, label = { Text("Dirección") })
                    OutlinedTextField(value = horario, onValueChange = { horario = it }, label = { Text("Horario") }, singleLine = true)
                    OutlinedTextField(value = telefono, onValueChange = { telefono = it }, label = { Text("Teléfono") }, singleLine = true)
                    OutlinedTextField(value = whatsapp, onValueChange = { whatsapp = it }, label = { Text("WhatsApp") }, singleLine = true)
                }
            }
        },
        confirmButton = {
            if (!unlocked) {
                Button(onClick = {
                    unlocked = if (initial) pinInput == confirmation && secrets.setPin(pinInput)
                        else secrets.verify(pinInput)
                    initial = !secrets.configured
                    pinError = !unlocked
                    pinInput = ""
                    confirmation = ""
                }) {
                    Text(if (initial) "Crear PIN" else "Desbloquear")
                }
            } else {
                Button(onClick = {
                    onSaveSucursal(
                        sucursalConfig.copy(
                            nombreSucursal = nombre.trim(),
                            direccion = direccion.trim(),
                            horario = horario.trim(),
                            telefono = telefono.trim(),
                            whatsapp = whatsapp.trim()
                        )
                    )
                    onDismiss()
                }) {
                    Text("Guardar")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (unlocked) {
                    TextButton(onClick = onResetSucursal) {
                        Text("Restaurar JSON")
                    }
                }
                if (!initial) TextButton(onClick = onDismiss) {
                    Text("Cerrar")
                }
            }
        }
    )
}

@Composable
private fun SecretField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password
        ))
}
