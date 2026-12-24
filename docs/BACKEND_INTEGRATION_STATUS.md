# Gestiora KMP · Integración Android con gestiora-api

## Estado

Android integra el contrato HTTP v1 de [OpenAPI](openapi.yaml). Toda decisión comercial y de revisión depende de un entitlement ES256 verificado localmente. Las builds por defecto se generan con el backend remoto y el checkout desactivados. La entrega requiere configurar y validar los servicios externos antes de habilitar el checkout.

La identidad Premium es una clave de instalación seudónima y el titular comercial se conserva en el backend. Se puede usar Gestiora sin cuenta. Las solicitudes Premium contienen evidencia de instalación, identificadores y datos comerciales. Los registros, adjuntos, diarios y backups clínicos se administran en el dispositivo.

## Módulos y archivos

| Módulo | Responsabilidad | Archivos |
| --- | --- | --- |
| Dominio compartido | Estados y resultados de compra, origen y scopes Premium | `PremiumBilling.kt` |
| Android, datos | Configuración, DTOs, Ktor, HTTPS, timeout y firma del body exacto | `PremiumApi.kt` |
| Android, seguridad | Clave EC P-256, JWK, RFC 7638, P1363, proveedor Standard, JWS, reloj y bóveda AES-GCM | `PremiumProtocol.kt`, `StandardPlayIntegrity.kt`, `PremiumEntitlementSecurity.kt` |
| Android, Billing | Catálogo de Play, consulta de compras, binding, verificación, bóveda, conciliación y recovery | `PlayPremiumBilling.kt`, `PurchaseResolution.kt`, `RemotePremium.kt` |
| Android, composición | Koin, lifecycle, conectividad, callbacks de revisión y recovery y guards de operaciones clínicas Premium | `GestioraApplication.kt`, `MainActivity.kt`, `AndroidPremiumAccount.kt`, `AndroidManifest.xml` |
| Presentación KMP | Guards por scope, ajustes, estados de checkout y pantallas nativas de recuperación y revisión | `App.kt`, `NavigationShell.kt`, `PrenatalHistoryScreen.kt`, `PrenatalStatistics.kt`, `PremiumBillingControls.kt`, `PremiumScreen.kt`, `SettingsScreen.kt`, `PremiumAccountControls.kt`, `PremiumAccountScreen.kt`, `premium_access.xml` en EN, ES y FR |
| Builds y pruebas | Separación de ambientes, dependencias y fixtures JVM | `androidApp/build.gradle.kts`, `gradle/libs.versions.toml`, `PremiumBillingTest.kt`, `PremiumRemoteTest.kt` |

iOS comparte estados, UI y recursos. Activación comercial y recuperación dependen del adaptador Android. La compilación iOS verifica Kotlin para el target de simulador arm64.

## Contrato móvil

| Endpoint | Uso del cliente |
| --- | --- |
| `POST /v1/installations/register` | `challenge` por operación, `register` para instalación comercial, `register_review` para revisión con prueba de clave |
| `POST /v1/billing/google/verify` | Envía `gestiora_premium` y el token de una compra completada obtenida de Play |
| `POST /v1/premium/refresh` | Revalida desde el ledger del backend. Firma de instalación sin Integrity |
| `POST /v1/premium/devices` | `prepare`, `list`, `pair`, `restore`, `rotate_code`, `revoke_code` y `revoke_device` |
| `POST /v1/review/activate` | Envía el código de revisión con prueba de clave |

El body JSON v1 se serializa una vez. El hash SHA‑256 cubre exactamente esos bytes. La prueba `GESTIORA-PROOF-V1` usa líneas LF sin terminador, vincula método, ruta, instalación, nonce y hash, y adjunta `X-Gestiora-Installation`, `X-Gestiora-Nonce` y `X-Gestiora-Signature`. El token Standard usa el dominio `GESTIORA-INTEGRITY-V1` y `X-Gestiora-Integrity`. Se pide en registro comercial, verificación y acciones sensibles de dispositivos. Revisión, listado, refresh y validación offline prescinden de Integrity. El proveedor se reutiliza mientras sea válido.

Una respuesta `Verified` concede acceso solo después de verificar firma y claims. Se distinguen `Rejected`, indisponibilidad temporal, límites, fallos de Integrity y errores de configuración. Los reintentos seleccionados conservan body y `operationId`, piden un challenge nuevo y firman una nueva prueba. Una mutación con respuesta incierta mantiene el body cifrado para reintento después de reiniciar el proceso. El límite local de conservación es de siete días y el servidor decide si el recibo sigue vigente. El significado público de `recovery_denied` cubre código inválido, consumido, revocado o evidencia comercial incompatible. El backend usa un error común para esos casos.

## Compra y restauración

- Android consulta el catálogo y las compras actuales en Google Play antes de iniciar checkout. Los precios, moneda y fases salen de las ofertas de Play. Mantiene `monthly` y `prepaid-1m`, `prepaid-2m`, `prepaid-3m`, `prepaid-4m`, `prepaid-6m` y `prepaid-8m`.
- El Worker en `sales_paused` rechaza `prepare` sin interrumpir verificación ni restauración. El cliente descarta una mutación pendiente ante el primer rechazo explícito `503 billing_disabled`. Conserva el recibo si hubo un intento anterior de resultado incierto. El último administrador activo no se puede revocar directamente.
- `prepare` debe devolver un binding válido antes de abrir checkout con `setObfuscatedAccountId`. Las compras pendientes se distinguen de las completadas. El acknowledgment lo realiza el backend después de persistir la compra y su job.
- La conciliación usa el backend para compras, renovaciones, vencimientos, revocaciones y tokens resultantes de recargas. El acceso al centro de suscripciones de Google Play queda disponible desde Planes para administrar la suscripción. La disponibilidad de la recarga en la interfaz de Play queda pendiente de la prueba con license testers.
- Al volver a primer plano, Android consulta Play. Si una compra completada necesita verificación, envía `autoRestore=true` en la solicitud firmada con Integrity. **Restaurar compras** fuerza otra consulta. Requiere migración 0005 y Worker compatible antes de distribuir este cliente.
- Una instalación nueva recibe solo acceso a la compra. La reinstalación genera otra clave, sin retirar la anterior. La restauración de Premium es independiente del respaldo clínico.
- Para administrar, recuperar una clave revocada o reemplazar una instalación de forma opcional, en **Ajustes → Administrar dispositivos Premium**, ingresa el código y, si corresponde, el ID del dispositivo que se reemplaza. Las altas nuevas se observan sin imponer cupos. Un código usado con éxito se reemplaza y el nuevo queda cifrado localmente hasta que la usuaria confirma que lo guardó.
- Para emparejar, muestra el ID del dispositivo nuevo. En un dispositivo autorizado, confirma ese ID y genera el código temporal. Ingresa el código en el nuevo dispositivo y restaura con su compra de Play. Puede haber hasta cinco minutos para completar el emparejamiento.
- La misma pantalla permite listar y revocar dispositivos y rotar o revocar el código. Si se pierden todos los administradores y el código, queda bloqueada la administración. La pérdida de las claves administrativas no impide restaurar el uso en una instalación nueva con una compra válida.

## Validación local

Se fijan claves públicas P‑256 por issuer, ambiente y `kid`. Se verifican `v`, `iss`, `aud`, `sub`, `env`, `product`, `source`, `jti`, `iat`, `exp`, `cnf.jkt`, `test` y `scopes`. `expiresAt` debe coincidir con `exp`. El JWT de compra expira como máximo a las 72 horas, con el vencimiento de la compra como tope en el servidor. El de revisión expira como máximo a las 24 horas. La app usa el `iat` firmado, la fecha HTTP cuando está disponible y el tiempo transcurrido en la solicitud para establecer un margen conservador.

La bóveda de Android cifra el JWT y la referencia temporal por separado del almacenamiento clínico. Un proceso nuevo puede recuperarlos en el mismo arranque. El reloj monotónico, el contador de arranques y la deriva del reloj de pared limitan el acceso offline. Un reinicio del dispositivo o un cambio relevante de reloj requiere revalidación online. En foreground la app comprueba el vencimiento y refresca cerca de la expiración o al recuperar conexión, con backoff si el servicio falla. La revocación definitiva borra la autorización local. Una revocación remota puede tardar en llegar a otro dispositivo offline hasta su `exp`.

Los scopes cubren registros avanzados, estadísticas, diario, PDF y adjuntos. La exportación y edición protegidas vuelven a comprobar autorización al ejecutar sus operaciones. El vencimiento no borra registros, archivos ni backups. Los adjuntos existentes conservan sus operaciones gratuitas previas.

## Configuración por ambiente

En la raíz del proyecto, usa el archivo local ignorado por Git gestiora.properties. Cada variante tiene su prefijo: gestiora.production. para productionRelease, gestiora.licenseTest. para licenseTestRelease y gestiora.debug. para internalDebug. Guarda solo configuración pública, ya que Gradle la incorpora en BuildConfig.

| Propiedad | Valor |
| --- | --- |
| `origin` | Origen HTTPS. Previsto para producción `https://api.gestiora.jecsdev.com`. En sandbox se configura explícitamente |
| `issuer` | Coincide exactamente con `ENTITLEMENT_ISSUER` del Worker del ambiente |
| `audience` | `com.jecsdev.gestiora` según el contrato del backend |
| `publicKeys` | Objeto JSON indexado por `kid`. Cada entrada contiene el JWK público `kty`, `crv`, `x` y `y`. Incluye ambas claves durante una rotación |
| `projectNumber` | Número del Cloud Project de Play Integrity del ambiente. Necesario para registro y verificación comercial |
| `remote` | `true` activa el cliente configurado. El valor por defecto es `false` |
| `management` | Habilita recuperación y administración de dispositivos. Hereda `checkout` si se omite. Puede mantenerse en `true` al pausar ventas con clientes existentes. Mostrar el ID solo exige configuración remota e Integrity |
| `checkout` | `true` permite intentar `prepare` con el cliente comercial configurado. El valor por defecto es `false` |

`productionRelease` valida grants de producción y compila sin previews ni mocks. `internalDebug` conserva el package `com.jecsdev.gestiora.debug` y la preview interna de UI. El backend y Play esperan el package `com.jecsdev.gestiora` para pruebas comerciales. La variante opcional `licenseTestRelease` usa ese package, el conjunto sandbox y los entry points sin previews. Habilítala para la sincronización de Android Studio con gestiora.enableLicenseTestVariant=true en gestiora.properties. En CLI o CI puedes usar -Pgestiora.enableLicenseTestVariant=true. Las propiedades Gradle tienen prioridad sobre el archivo local. Los valores previos gestiora.sandbox.* sirven de respaldo para ambos perfiles sandbox, salvo checkout en debug, que requiere gestiora.debug.checkout=true. Úsala únicamente en el track de pruebas sujeto a license testers.

## Validación ejecutada

| Validación | Resultado |
| --- | --- |
| `:androidApp:testInternalDebugUnitTest` | 27 pruebas, 0 fallos. Incluye 17 de Billing y Premium |
| `testAndroidHostTest` | 129 pruebas, 0 fallos |
| `:shared:data:datasources-core:connectedAndroidDeviceTest` | 7 pruebas, 0 fallos en Samsung SM‑A546E con Android 16 |
| `:androidApp:assembleInternalDebug` | APK generado |
| `:androidApp:bundleProductionRelease` | AAB generado con R8 |
| `:androidApp:bundleLicenseTestRelease` | AAB sandbox generado con R8, usando la variante opcional |
| `:shared:presentation:ui:compileKotlinIosSimulatorArm64` | Compilación correcta. La ejecución del simulador se valida en macOS |
| `git diff --check` | Correcto |

Verificado también que el `BuildConfig` de los tres artefactos se generó con `PREMIUM_REMOTE=false` y `PREMIUM_CHECKOUT=false`.

Las pruebas JVM generan claves de fixture y envían solicitudes mediante Ktor MockEngine. Combinan verificación JWS, body exacto, firma/nonce nuevos, autorización de dispositivo, recuperación tras pérdida de respuesta, reinicio de proceso simulado, reloj, rechazo y revocación. Las pruebas del almacenamiento clínico usan su paquete de instrumentación y fixtures locales.

## Pruebas externas pendientes

1. Preparar el Worker y los secretos en sandbox. Verificar `BILLING_MODE=license_test` y la firma sandbox. Vincular Play Integrity con el proyecto de QA, cargar el certificado de Play App Signing y configurar el número en Gradle.
2. Agregar los probadores en el track de pruebas y en la lista de license testers de Play Console. Generar `bundleLicenseTestRelease` con la opción de variante, las propiedades sandbox, un version code disponible y la firma de subida correspondiente. Mantener ese AAB en el track de pruebas.
3. Desde Google Play, confirma que el diálogo identifica la cuenta del license tester y muestra métodos de pago de prueba. Comprueba el catálogo, compra de prueba mensual, prepago y recarga. Probar método de pago de prueba con estado pendiente, cancelación y expiración. Confirmar acknowledgment y RTDN en el Worker.
4. Con dos instalaciones de prueba, verificar restauración con la cuenta de Play que compró, emparejamiento, código de reemplazo, revocación, más de tres instalaciones y transferencia. Repetir tras reinstalar, después de reiniciar el dispositivo y con red intermitente. Verificar acceso local al expirar y conservación de los registros de prueba.
5. Usar una campaña de revisión en producción con checkout desactivado. Validar una activación, renovación y expiración en un AAB de producción distribuido por Play. Verificar los cinco scopes y la traducción de los estados.

Guías oficiales para [license testing](https://developer.android.com/google/play/billing/test), [recargas de prepago](https://developer.android.com/google/play/billing/subscriptions#prepaid) y [Play Integrity Standard](https://developer.android.com/google/play/integrity/standard).

### Play Console · App access

> Open Gestiora and complete the initial setup. From the Home screen, open Settings and select Reviewer access. Enter the review code provided in Play Console and tap Activate. Return to Settings and select Premium to open the features. Reviewer access is free and requires an internet connection for activation. No Gestiora account is required.

Generar el código activo en el backend y consignarlo directamente en Play Console después de validar los pasos con el AAB de producción.

### Checklist de habilitación comercial

- [ ] Sandbox probado de extremo a extremo con license testers y dos dispositivos.
- [ ] Play siguió verificando renovaciones y recargas. Worker confirmó acknowledgment y persistencia de RTDN.
- [ ] Entorno, issuer, claves públicas, proyecto de Integrity, certificado y versión de Play coinciden.
- [ ] Activación de revisores verificada en producción con checkout desactivado.
- [ ] Planes, precios, política de privacidad y declaraciones de Play Console revisados para la versión monetizada.
- [ ] Decisión explícita de habilitar `BILLING_MODE=commercial` y `gestiora.production.checkout=true` en una entrega posterior.
