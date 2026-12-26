package np.org.batomesh

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.data.*
import np.org.batomesh.protocol.*
import np.org.batomesh.service.BatoMeshService
import np.org.batomesh.transport.*
import np.org.batomesh.ui.BatoStrings
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : Activity(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var app: BatoMeshApp
    private lateinit var rootLayout: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var contentContainer: LinearLayout
    private lateinit var headerTitle: TextView
    private lateinit var langBtn: Button
    private lateinit var navRow: LinearLayout

    private var activeTab = 0 // 0=Feed, 1=Report, 2=Radar, 3=Convoy, 4=Mesh
    private var isNepali = false
    private var myCorridor = "PRITHVI"
    private var feedFilter = 0 // 0=All, 1=Landslide, 2=Block, 3=SOS, 4=Corridor

    private var userLat = 27.7172
    private var userLon = 85.3240
    private var userAltM = 1350
    private var isLiveGps = false
    private var compassHeading = 0f

    private var selectedHazard = HazardType.LANDSLIDE
    private var selectedStatus = RoadStatus.BLOCKED_ALL
    private var selectedChannelIdHex = "00000000"
    private var selectedPassphrase: String? = null
    private var mbtilesUri: String? = null
    private var exportedQrText: String? = null

    private var sensorManager: SensorManager? = null
    private var locationManager: LocationManager? = null

    private val locationListener = LocationListener { loc: Location ->
        userLat = loc.latitude
        userLon = loc.longitude
        userAltM = loc.altitude.toInt()
        isLiveGps = true
        renderCurrentTab()
    }

    // Sleek Obsidian Palette (v1.1.0)
    private val cBg = Color.parseColor("#0B1120")
    private val cSurface = Color.parseColor("#131C31")
    private val cCard = Color.parseColor("#1B2742")
    private val cBorder = Color.parseColor("#2A3B5C")
    private val cAmber = Color.parseColor("#F59E0B")
    private val cCrimson = Color.parseColor("#F43F5E")
    private val cEmerald = Color.parseColor("#10B981")
    private val cCyan = Color.parseColor("#38BDF8")
    private val cText = Color.parseColor("#F8FAFC")
    private val cMuted = Color.parseColor("#94A3B8")

    private var startupFailed = false

    private fun showStartupError(t: Throwable) {
        startupFailed = true
        val trace = "BatoMesh startup error:\n\n" + t.stackTraceToString()
        runCatching { File(filesDir, "last_crash.txt").writeText(trace) }
        val tv = TextView(this).apply {
            text = trace
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(36, 80, 36, 64)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            app = application as BatoMeshApp

            window.statusBarColor = cBg
            window.navigationBarColor = cSurface

            buildRootShell()
            setContentView(rootLayout)

            startSensorsAndLocation()
            observeMeshState()
            renderCurrentTab()
        } catch (t: Throwable) {
            showStartupError(t)
        }
    }

    override fun onResume() {
        super.onResume()
        if (startupFailed) return
        try {
            app.transportManager.checkRadioReadiness()
            renderCurrentTab()
        } catch (t: Throwable) {
            showStartupError(t)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        sensorManager?.unregisterListener(this)
        runCatching { locationManager?.removeUpdates(locationListener) }
        super.onDestroy()
    }

    private fun observeMeshState() {
        scope.launch {
            combine(
                app.repository.packets,
                app.transportManager.bleTransport.peers,
                app.transportManager.meshActive,
                app.repository.relayedTodayCount,
                app.transportManager.hotspotRelay.state
            ) { _, _, _, _, _ -> Unit }.collect {
                if (!startupFailed) {
                    try { renderCurrentTab() } catch (t: Throwable) { showStartupError(t) }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSensorsAndLocation() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { s ->
            sensorManager?.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
        }
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        runCatching {
            val last = locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) {
                userLat = last.latitude
                userLon = last.longitude
                userAltM = last.altitude.toInt()
                isLiveGps = true
            }
            locationManager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000L, 10f, locationListener)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            val rotMat = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(rotMat, event.values)
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotMat, orientation)
            compassHeading = (Math.toDegrees(orientation[0].toDouble()).toFloat() + 360f) % 360f
            if (activeTab == 2) renderCurrentTab()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(color: Int, radiusDp: Int = 12): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun buildRootShell() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(cSurface)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = TextView(this).apply {
            text = "BatoMesh"
            setTextColor(cText)
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        langBtn = makeBtn("नेपाली", cCard, cAmber) {
            isNepali = !isNepali
            renderCurrentTab()
        }
        topBar.addView(headerTitle)
        topBar.addView(langBtn)
        rootLayout.addView(topBar)

        // Main Scrollable Area
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(16))
        }
        contentScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(contentContainer)
        }
        rootLayout.addView(contentScroll)

        // Bottom Navigation Bar
        navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(cSurface)
            setPadding(dp(4), dp(6), dp(4), dp(8))
        }
        rootLayout.addView(navRow)
    }

    private fun renderNav() {
        val strings = BatoStrings.get(isNepali)
        headerTitle.text = strings.appTitle
        langBtn.text = if (isNepali) "EN" else "नेपाली"

        navRow.removeAllViews()
        val tabs = listOf(
            "📡\n${strings.tabFeed}",
            "➕\n${strings.tabReport}",
            "🧭\n${strings.tabRadar}",
            "💬\n${strings.tabConvoy}",
            "⚙\n${strings.tabDiag}"
        )
        tabs.forEachIndexed { idx, label ->
            val selected = activeTab == idx
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                setTextColor(if (selected) cBg else cMuted)
                background = roundedBg(if (selected) cAmber else cSurface, 10)
                setPadding(dp(2), dp(6), dp(2), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    activeTab = idx
                    renderCurrentTab()
                }
            }
            navRow.addView(btn)
        }
    }

    private fun renderCurrentTab() {
        renderNav()
        contentContainer.removeAllViews()
        renderRadioBanner()
        when (activeTab) {
            0 -> renderLiveFeed()
            1 -> renderReportScreen()
            2 -> renderRadarScreen()
            3 -> renderConvoyScreen()
            4 -> renderDiagnosticsScreen()
        }
    }

    private fun renderRadioBanner() {
        val r = app.transportManager.checkRadioReadiness()
        if (r.allReady && r.batteryUnrestricted) return
        val strings = BatoStrings.get(isNepali)

        val card = makeCard(if (!r.allReady) Color.parseColor("#3B161B") else Color.parseColor("#3B2B10"))
        card.addView(makeText(strings.radioBannerTitle, 14f, cText, bold = true))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        if (!r.permissionsGranted) {
            row.addView(makeSmallBtn("Permissions", cAmber, cBg) {
                requestPermissions(MeshTransportManager.requiredPermissions().toTypedArray(), 1001)
            })
        }
        if (!r.bluetoothEnabled) {
            row.addView(makeSmallBtn("Enable BT", cAmber, cBg) {
                runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            })
        }
        if (!r.locationEnabled) {
            row.addView(makeSmallBtn("Enable GPS", cAmber, cBg) {
                runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            })
        }
        if (!r.batteryUnrestricted) {
            row.addView(makeSmallBtn("Battery OK", cCard, cText) {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:$packageName")
                        }
                    )
                }
            })
        }
        card.addView(row)
        contentContainer.addView(card)
    }

    // --- TAB 0: LIVE FEED ---
    private fun renderLiveFeed() {
        val strings = BatoStrings.get(isNepali)
        val meshActive = app.transportManager.meshActive.value
        val scanMode = app.transportManager.scanMode.value
        val peers = app.transportManager.bleTransport.peers.value.size
        val relayed = app.repository.relayedTodayCount.value
        val allPackets = app.repository.packets.value

        // Mesh Pulse Card
        val pulse = makeCard(cCard)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusCol.addView(
            makeText(
                if (meshActive) "● ${strings.meshActive}" else "○ ${strings.meshPaused}",
                16f,
                if (meshActive) cEmerald else cAmber,
                bold = true
            )
        )
        statusCol.addView(
            makeText(
                "${strings.peersSeen}: $peers • ${strings.relayed}: $relayed • ${strings.cached}: ${allPackets.size}",
                12f,
                cMuted
            )
        )
        val toggleBtn = makeBtn(
            if (meshActive) "Stop" else "Start",
            if (meshActive) cCrimson else cEmerald,
            Color.WHITE
        ) {
            if (meshActive) BatoMeshService.stop(this) else BatoMeshService.start(this)
        }
        topRow.addView(statusCol)
        topRow.addView(toggleBtn)
        pulse.addView(topRow)

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        modeRow.addView(
            makeSmallBtn(
                strings.highwayMode,
                if (scanMode == BleScanMode.HIGHWAY_FAST_PASS) cAmber else cSurface,
                if (scanMode == BleScanMode.HIGHWAY_FAST_PASS) cBg else cText
            ) {
                app.transportManager.setScanMode(BleScanMode.HIGHWAY_FAST_PASS)
                renderCurrentTab()
            }
        )
        modeRow.addView(
            makeSmallBtn(
                strings.trekMode,
                if (scanMode == BleScanMode.TREK_BATTERY_SAVER) cAmber else cSurface,
                if (scanMode == BleScanMode.TREK_BATTERY_SAVER) cBg else cText
            ) {
                app.transportManager.setScanMode(BleScanMode.TREK_BATTERY_SAVER)
                renderCurrentTab()
            }
        )
        pulse.addView(modeRow)
        val hsState = app.transportManager.hotspotRelay.state.value
        val hsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        hsRow.addView(
            makeSmallBtn(
                if (hsState.running) "📶 Hotspot ON (${hsState.clientsServed})" else "📶 Start Hotspot Relay",
                if (hsState.running) cEmerald else cSurface,
                if (hsState.running) cBg else cCyan
            ) {
                if (hsState.running) app.transportManager.hotspotRelay.stop()
                else app.transportManager.hotspotRelay.start(tryLocalHotspot = true)
                renderCurrentTab()
            }
        )
        pulse.addView(hsRow)
        if (hsState.running) {
            val info = buildString {
                if (hsState.ssid.isNotBlank()) append("Wi-Fi: ${hsState.ssid}  Pass: ${hsState.passphrase}\n")
                append("Portal & APK: ${hsState.serverUrl}")
            }
            pulse.addView(makeText(info, 11f, cCyan, mono = true))
        }
        contentContainer.addView(pulse)

        // Quick Broadcast Any Message Card
        val bcastCard = makeCard(cSurface)
        bcastCard.addView(makeText("📡 Quick Broadcast (Any Message)", 13f, cAmber, bold = true))
        val bcastRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        val bcastInput = EditText(this).apply {
            hint = "Type any message to broadcast to mesh..."
            setHintTextColor(cMuted)
            setTextColor(cText)
            textSize = 13f
            background = roundedBg(cBg, 10)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, dp(6), 0)
            }
        }
        bcastRow.addView(bcastInput)
        bcastRow.addView(makeSmallBtn("Broadcast", cAmber, cBg) {
            val txt = bcastInput.text.toString().trim()
            if (txt.isNotEmpty()) {
                val pkt = BatoCrypto.createSignedPacket(
                    identity = app.repository.identity.value,
                    packetType = PacketType.CONVOY_CHAT,
                    payloadObj = BatoPayload(
                        hazardType = HazardType.CHAT_NOTE,
                        roadStatus = RoadStatus.UNKNOWN,
                        corridorId = myCorridor,
                        note = txt.take(160),
                        authorAlias = app.repository.identity.value.alias
                    ),
                    lat = userLat, lon = userLon, altitudeM = userAltM, ttlHours = 24
                )
                app.repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
                app.transportManager.notifyInventoryChanged()
                toast("Broadcasted to mesh!")
                renderCurrentTab()
            }
        })
        bcastCard.addView(bcastRow)
        contentContainer.addView(bcastCard)

        // Filter Chips
        val filterScroll = HorizontalScrollView(this).apply { setPadding(0, dp(4), 0, dp(6)) }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            strings.filterAll,
            strings.filterLandslide,
            strings.filterBlock,
            strings.filterSos,
            "${strings.filterCorridor} ($myCorridor)"
        ).forEachIndexed { idx, label ->
            filterRow.addView(
                makeSmallBtn(
                    label,
                    if (feedFilter == idx) cAmber else cSurface,
                    if (feedFilter == idx) cBg else cText
                ) {
                    feedFilter = idx
                    renderCurrentTab()
                }
            )
        }
        filterScroll.addView(filterRow)
        contentContainer.addView(filterScroll)

        // Filter Packets
        val filtered = allPackets.filter { sp ->
            val pkt = sp.packet
            if (!pkt.isPublicChannel) return@filter false
            val pl = app.repository.resolvePayload(pkt) ?: return@filter false
            when (feedFilter) {
                1 -> pl.hazardType == HazardType.LANDSLIDE
                2 -> pl.roadStatus == RoadStatus.BLOCKED_ALL || pl.hazardType == HazardType.TRAFFIC_BLOCK
                3 -> pkt.packetType == PacketType.SOS_BEACON || pl.hazardType == HazardType.SOS_EMERGENCY
                4 -> pl.corridorId.equals(myCorridor, ignoreCase = true)
                else -> true
            }
        }

        if (filtered.isEmpty()) {
            val empty = makeCard(cSurface)
            empty.addView(
                makeText(
                    if (isNepali) "अहिले कुनै मेस सूचना छैन।" else "No mesh alerts cached yet.",
                    15f, cText, bold = true
                )
            )
            empty.addView(
                makeText(
                    if (isNepali) "रिपोर्ट ट्याबबाट सूचना पठाउनुहोस् वा निदान ट्याबमा सिमुलेसन चलाउनुहोस्।"
                    else "Broadcast a report in Report tab or run Multi-Hop Sync in Mesh tab.",
                    12f, cMuted
                )
            )
            contentContainer.addView(empty)
        } else {
            filtered.forEach { sp ->
                val pkt = sp.packet
                val pl = app.repository.resolvePayload(pkt) ?: return@forEach
                val sigOk = BatoCrypto.verifyPacketSignature(pkt)
                val distKm = GeoUtils.distanceKm(userLat, userLon, pkt.latitude, pkt.longitude)
                val brg = GeoUtils.bearingDegrees(userLat, userLon, pkt.latitude, pkt.longitude)
                val dir = GeoUtils.cardinalDirection(brg)

                val card = makeCard(cSurface)
                val title = if (isNepali) pl.hazardType.labelNe else pl.hazardType.labelEn
                val status = if (isNepali) pl.roadStatus.labelNe else pl.roadStatus.labelEn
                val stColor = when (pl.roadStatus) {
                    RoadStatus.BLOCKED_ALL -> cCrimson
                    RoadStatus.TWO_WHEELER_OK, RoadStatus.ONE_WAY -> cAmber
                    RoadStatus.CLEARED -> cEmerald
                    else -> cCyan
                }

                card.addView(makeText("$title  [$status]", 15f, stColor, bold = true))
                card.addView(
                    makeText(
                        "${NepalCorridors.displayName(pl.corridorId, isNepali)} • ${GeoUtils.formatDistance(distKm)} $dir (${brg.toInt()}°) • ${pkt.altitudeM}m",
                        12f, cCyan
                    )
                )
                if (pl.note.isNotBlank()) {
                    card.addView(makeText(pl.note, 14f, cText))
                }
                card.addView(
                    makeText(
                        "${BikramSambat.formatDualTimestamp(pkt.timestampUtc, isNepali)} • ${pkt.hopCount} hops • ${if (sigOk) "✓ Ed25519" else "✗ Invalid"}",
                        11f, cMuted
                    )
                )

                val actRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                actRow.addView(makeSmallBtn(strings.confirmBlocked, cCard, cText) {
                    corroborate(pkt, true)
                })
                actRow.addView(makeSmallBtn(strings.markCleared, cEmerald, cBg) {
                    corroborate(pkt, false)
                })
                if (pkt.packetType == PacketType.SOS_BEACON || pl.hazardType == HazardType.LANDSLIDE) {
                    actRow.addView(makeSmallBtn(strings.smsFallback, cCrimson, Color.WHITE) {
                        SmsEmergencyComposer.launchSmsComposer(this, pkt, pl)
                    })
                }
                card.addView(actRow)
                contentContainer.addView(card)
            }
        }
    }

    private fun corroborate(original: BatoPacket, stillBlocked: Boolean) {
        val origPl = app.repository.resolvePayload(original) ?: return
        val pkt = BatoCrypto.createSignedPacket(
            identity = app.repository.identity.value,
            packetType = PacketType.CORROBORATION,
            payloadObj = BatoPayload(
                hazardType = if (stillBlocked) origPl.hazardType else HazardType.ROAD_CLEARED,
                roadStatus = if (stillBlocked) origPl.roadStatus else RoadStatus.CLEARED,
                corridorId = origPl.corridorId,
                note = if (stillBlocked) "Confirmed still blocked" else "Verified cleared by passing node",
                authorAlias = app.repository.identity.value.alias,
                refPacketIdHex = original.packetIdHex
            ),
            lat = userLat, lon = userLon, altitudeM = userAltM, ttlHours = 12
        )
        app.repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
        app.transportManager.notifyInventoryChanged()
        toast("Corroboration signed (${pkt.packetIdHex.take(8)})")
        renderCurrentTab()
    }

    // --- TAB 1: REPORT HAZARD ---
    private fun renderReportScreen() {
        val strings = BatoStrings.get(isNepali)
        contentContainer.addView(makeText(strings.reportTitle, 18f, cText, bold = true))
        contentContainer.addView(
            makeText(
                "GPS: ${"%.5f".format(userLat)}, ${"%.5f".format(userLon)} • ${userAltM}m (${if (isLiveGps) "Live" else "Cached"})",
                12f, cCyan
            )
        )

        val tiles = listOf(
            HazardType.LANDSLIDE to cCrimson,
            HazardType.TRAFFIC_BLOCK to cAmber,
            HazardType.BRIDGE_FLOOD to cCrimson,
            HazardType.ROAD_CLEARED to cEmerald,
            HazardType.FUEL_EV_OPEN to cEmerald,
            HazardType.SOS_EMERGENCY to cCrimson
        )
        for (i in tiles.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
            }
            for (c in 0..1) {
                val (hz, accent) = tiles[i + c]
                val sel = selectedHazard == hz
                val b = Button(this).apply {
                    text = if (isNepali) hz.labelNe else hz.labelEn
                    isAllCaps = false
                    textSize = 13f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(if (sel) cBg else cText)
                    background = roundedBg(if (sel) accent else cSurface, 12)
                    layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                        setMargins(dp(4), 0, dp(4), 0)
                    }
                    setOnClickListener {
                        selectedHazard = hz
                        if (hz == HazardType.ROAD_CLEARED) selectedStatus = RoadStatus.CLEARED
                        if (hz == HazardType.SOS_EMERGENCY) selectedStatus = RoadStatus.BLOCKED_ALL
                        renderCurrentTab()
                    }
                }
                row.addView(b)
            }
            contentContainer.addView(row)
        }

        contentContainer.addView(makeText(strings.selectCorridor, 14f, cText, bold = true))
        val corrScroll = HorizontalScrollView(this).apply { setPadding(0, dp(4), 0, dp(6)) }
        val corrRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        NepalCorridors.all.forEach { cor ->
            corrRow.addView(
                makeSmallBtn(
                    if (isNepali) cor.nameNe else cor.nameEn,
                    if (myCorridor == cor.id) cAmber else cSurface,
                    if (myCorridor == cor.id) cBg else cText
                ) {
                    myCorridor = cor.id
                    renderCurrentTab()
                }
            )
        }
        corrScroll.addView(corrRow)
        contentContainer.addView(corrScroll)

        contentContainer.addView(makeText(strings.selectStatus, 14f, cText, bold = true))
        val stRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        listOf(RoadStatus.BLOCKED_ALL, RoadStatus.TWO_WHEELER_OK, RoadStatus.ONE_WAY, RoadStatus.CLEARED).forEach { st ->
            stRow.addView(
                makeSmallBtn(
                    if (isNepali) st.labelNe else st.labelEn,
                    if (selectedStatus == st) cAmber else cSurface,
                    if (selectedStatus == st) cBg else cText
                ) {
                    selectedStatus = st
                    renderCurrentTab()
                }
            )
        }
        contentContainer.addView(stRow)

        val noteInput = EditText(this).apply {
            hint = strings.optionalNote
            setHintTextColor(cMuted)
            setTextColor(cText)
            background = roundedBg(cSurface, 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        contentContainer.addView(noteInput)

        val sendBtn = makeBtn(strings.broadcastNow, cAmber, cBg) {
            val pType = when (selectedHazard) {
                HazardType.SOS_EMERGENCY -> PacketType.SOS_BEACON
                HazardType.WEATHER_TRAIL -> PacketType.WEATHER_TRAIL
                else -> PacketType.ROAD_HAZARD
            }
            val ttl = if (pType == PacketType.SOS_BEACON) 72 else if (selectedHazard == HazardType.LANDSLIDE) 24 else 6
            val pkt = BatoCrypto.createSignedPacket(
                identity = app.repository.identity.value,
                packetType = pType,
                payloadObj = BatoPayload(
                    hazardType = selectedHazard,
                    roadStatus = selectedStatus,
                    corridorId = myCorridor,
                    note = noteInput.text.toString().trim().take(72),
                    authorAlias = app.repository.identity.value.alias
                ),
                lat = userLat, lon = userLon, altitudeM = userAltM, ttlHours = ttl
            )
            app.repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
            app.transportManager.notifyInventoryChanged()
            toast("Signed & broadcast ${pkt.packetIdHex.take(8)}")
            activeTab = 0
            renderCurrentTab()
        }
        (sendBtn.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(12)
        contentContainer.addView(sendBtn)
    }

    // --- TAB 2: OFFLINE RADAR & MAP ---
    private fun renderRadarScreen() {
        val strings = BatoStrings.get(isNepali)
        contentContainer.addView(makeText(strings.radarTitle, 18f, cText, bold = true))
        contentContainer.addView(
            makeText(
                "Heading: ${compassHeading.toInt()}° ${GeoUtils.cardinalDirection(compassHeading.toDouble())} • Scale: 100 km",
                12f, cCyan
            )
        )

        val packets = app.repository.packets.value
        val radarView = object : View(this) {
            private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(90, 56, 189, 248)
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            private val northPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cCrimson
                strokeWidth = 5f
            }
            private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val maxR = minOf(cx, cy) - 16f

                listOf(0.33f, 0.66f, 1.0f).forEach { f ->
                    canvas.drawCircle(cx, cy, maxR * f, ringPaint)
                }
                val nRad = Math.toRadians(-compassHeading.toDouble() - 90.0)
                canvas.drawLine(
                    cx, cy,
                    cx + (maxR * cos(nRad)).toFloat(),
                    cy + (maxR * sin(nRad)).toFloat(),
                    northPaint
                )
                dotPaint.color = cEmerald
                canvas.drawCircle(cx, cy, 10f, dotPaint)

                packets.forEach { sp ->
                    val pkt = sp.packet
                    val pl = app.repository.resolvePayload(pkt)
                    val dist = GeoUtils.distanceKm(userLat, userLon, pkt.latitude, pkt.longitude)
                    val brg = GeoUtils.bearingDegrees(userLat, userLon, pkt.latitude, pkt.longitude)
                    val rel = Math.toRadians(brg - compassHeading.toDouble() - 90.0)
                    val norm = (dist / 100.0).coerceIn(0.08, 0.95)
                    val bx = cx + (maxR * norm * cos(rel)).toFloat()
                    val by = cy + (maxR * norm * sin(rel)).toFloat()
                    dotPaint.color = when {
                        pkt.packetType == PacketType.SOS_BEACON -> cCrimson
                        pl?.roadStatus == RoadStatus.CLEARED -> cEmerald
                        else -> cAmber
                    }
                    canvas.drawCircle(bx, by, 12f, dotPaint)
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260))
            background = roundedBg(cSurface, 12)
        }
        contentContainer.addView(radarView)

        val mapBtn = makeBtn(strings.loadMbtiles, cCard, cAmber) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            runCatching { startActivityForResult(intent, 2002) }
        }
        contentContainer.addView(mapBtn)
        if (mbtilesUri != null) {
            contentContainer.addView(makeText("Active local tile file: $mbtilesUri", 12f, cEmerald))
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2002 && resultCode == RESULT_OK) {
            mbtilesUri = data?.data?.toString()
            toast("Loaded local map archive")
            renderCurrentTab()
        }
    }

    // --- TAB 3: CONVOY & OPEN CHAT ---
    private fun renderConvoyScreen() {
        val strings = BatoStrings.get(isNepali)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(makeText(strings.convoyTitle, 18f, cText, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(makeSmallBtn("★ Pair", cCyan, cBg) { showCompanionPairingDialog() })
        top.addView(makeSmallBtn("+ Convoy", cAmber, cBg) { showJoinConvoyDialog() })
        contentContainer.addView(top)

        // Paired Companions Strip
        val companions = app.repository.companions.value
        if (companions.isNotEmpty()) {
            contentContainer.addView(makeText("★ Paired Companions (${companions.size})", 12f, cCyan, bold = true))
            val compScroll = HorizontalScrollView(this).apply { setPadding(0, dp(2), 0, dp(4)) }
            val compRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            companions.forEach { c ->
                compRow.addView(
                    makeSmallBtn(
                        "★ ${c.name}",
                        if (selectedChannelIdHex == c.channelIdHex) cCyan else cSurface,
                        if (selectedChannelIdHex == c.channelIdHex) cBg else cText
                    ) {
                        selectedChannelIdHex = c.channelIdHex
                        selectedPassphrase = c.passphrase
                        renderCurrentTab()
                    }
                )
            }
            compScroll.addView(compRow)
            contentContainer.addView(compScroll)
        }

        val chScroll = HorizontalScrollView(this).apply { setPadding(0, dp(6), 0, dp(6)) }
        val chRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chRow.addView(
            makeSmallBtn(
                strings.publicMeshChannel,
                if (selectedChannelIdHex == "00000000") cAmber else cSurface,
                if (selectedChannelIdHex == "00000000") cBg else cText
            ) {
                selectedChannelIdHex = "00000000"
                selectedPassphrase = null
                renderCurrentTab()
            }
        )
        app.repository.convoyChannels.value.forEach { ch ->
            chRow.addView(
                makeSmallBtn(
                    "🔒 ${ch.name}",
                    if (selectedChannelIdHex == ch.channelIdHex) cAmber else cSurface,
                    if (selectedChannelIdHex == ch.channelIdHex) cBg else cText
                ) {
                    selectedChannelIdHex = ch.channelIdHex
                    selectedPassphrase = ch.passphrase
                    renderCurrentTab()
                }
            )
        }
        chScroll.addView(chRow)
        contentContainer.addView(chScroll)

        val msgInput = EditText(this).apply {
            hint = if (selectedPassphrase == null) "Public signed message..." else "Encrypted convoy message..."
            setHintTextColor(cMuted)
            setTextColor(cText)
            background = roundedBg(cSurface, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val sendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        msgInput.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        sendRow.addView(msgInput)
        sendRow.addView(makeSmallBtn("Send", cEmerald, cBg) {
            val txt = msgInput.text.toString().trim()
            if (txt.isNotEmpty()) {
                val pkt = BatoCrypto.createSignedPacket(
                    identity = app.repository.identity.value,
                    packetType = PacketType.CONVOY_CHAT,
                    payloadObj = BatoPayload(
                        hazardType = HazardType.CHAT_NOTE,
                        roadStatus = RoadStatus.UNKNOWN,
                        corridorId = myCorridor,
                        note = txt.take(160),
                        authorAlias = app.repository.identity.value.alias
                    ),
                    lat = userLat, lon = userLon, altitudeM = userAltM, ttlHours = 24,
                    channelPassphrase = selectedPassphrase
                )
                app.repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
                app.transportManager.notifyInventoryChanged()
                renderCurrentTab()
            }
        })
        contentContainer.addView(sendRow)

        val msgs = app.repository.packets.value.filter {
            it.packet.channelIdHex == selectedChannelIdHex &&
                (it.packet.packetType == PacketType.CONVOY_CHAT || selectedChannelIdHex != "00000000")
        }
        msgs.forEach { sp ->
            val pl = app.repository.resolvePayload(sp.packet)
            val card = makeCard(cSurface)
            card.addView(makeText("${pl?.authorAlias?.ifBlank { sp.packet.authorKeyHex.take(8) } ?: sp.packet.authorKeyHex.take(8)} • ${sp.packet.hopCount} hops", 11f, cCyan))
            card.addView(makeText(pl?.note ?: "[Encrypted — passphrase required]", 14f, cText))
            card.addView(makeText(BikramSambat.formatDualTimestamp(sp.packet.timestampUtc, isNepali), 11f, cMuted))
            contentContainer.addView(card)
        }
    }

    private fun showCompanionPairingDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        val groupEt = EditText(this).apply { hint = "Companion / Group Name (e.g. Family)" }
        val passEt = EditText(this).apply { hint = "Secret Passphrase (for new invite)" }
        val codeEt = EditText(this).apply { hint = "OR paste BATOPAIR1|... code to join" }
        box.addView(groupEt)
        box.addView(passEt)
        box.addView(codeEt)
        AlertDialog.Builder(this)
            .setTitle("Pair Companion (Online / Offline)")
            .setView(box)
            .setPositiveButton("Pair / Share") { _, _ ->
                val pasted = codeEt.text.toString().trim()
                if (pasted.startsWith("BATOPAIR1|")) {
                    val paired = app.repository.pairWithCompanionCode(pasted)
                    if (paired != null) {
                        selectedChannelIdHex = paired.channelIdHex
                        selectedPassphrase = paired.passphrase
                        toast("Paired with ${paired.name}!")
                        renderCurrentTab()
                    } else {
                        toast("Invalid pairing code")
                    }
                } else {
                    val g = groupEt.text.toString().trim().ifBlank { "Companion" }
                    val p = passEt.text.toString().trim().ifBlank {
                        "BM-" + (100000..999999).random()
                    }
                    val invite = app.repository.generateCompanionInviteCode(g, p)
                    val chId = BatoCrypto.deriveChannelId(p).joinToString("") { "%02x".format(it) }
                    selectedChannelIdHex = chId
                    selectedPassphrase = p
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Pair with me on BatoMesh:\n$invite")
                    }
                    runCatching { startActivity(Intent.createChooser(share, "Share Companion Pairing Code")) }
                    renderCurrentTab()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showJoinConvoyDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        val nameEt = EditText(this).apply { hint = "Convoy Name (e.g. Mustang Riders)" }
        val passEt = EditText(this).apply { hint = "Shared Passphrase" }
        box.addView(nameEt)
        box.addView(passEt)
        AlertDialog.Builder(this)
            .setTitle("Join / Create Encrypted Convoy")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = nameEt.text.toString().trim()
                val p = passEt.text.toString().trim()
                if (n.isNotEmpty() && p.isNotEmpty()) {
                    app.repository.addConvoyChannel(n, p)
                    toast("Convoy saved")
                    renderCurrentTab()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- TAB 4: DIAGNOSTICS, PROTOCOL & OFFLINE SHARE ---
    private fun renderDiagnosticsScreen() {
        val strings = BatoStrings.get(isNepali)
        val id = app.repository.identity.value
        val packets = app.repository.packets.value
        val peers = app.transportManager.bleTransport.peers.value

        contentContainer.addView(makeText(strings.diagTitle, 18f, cText, bold = true))

        val hsState = app.transportManager.hotspotRelay.state.value
        val hsCard = makeCard(cCard)
        hsCard.addView(makeText("📶 Wi-Fi Hotspot Relay (Xender-Style)", 15f, cText, bold = true))
        hsCard.addView(makeText("Status: ${hsState.statusNote} • Clients served: ${hsState.clientsServed}", 12f, cMuted))
        if (hsState.running) {
            if (hsState.ssid.isNotBlank()) {
                hsCard.addView(makeText("SSID: ${hsState.ssid}  |  Pass: ${hsState.passphrase}", 12f, cAmber, mono = true))
            }
            hsCard.addView(makeText("Open on any phone: ${hsState.serverUrl}", 12f, cCyan, mono = true))
        }
        hsCard.addView(
            makeBtn(
                if (hsState.running) "Stop Hotspot Relay" else "Start Local Hotspot + APK Portal",
                if (hsState.running) cCrimson else cCyan,
                if (hsState.running) Color.WHITE else cBg
            ) {
                if (hsState.running) app.transportManager.hotspotRelay.stop()
                else app.transportManager.hotspotRelay.start(tryLocalHotspot = true)
                renderCurrentTab()
            }
        )
        contentContainer.addView(hsCard)

        val shareCard = makeCard(cCard)
        shareCard.addView(makeBtn(strings.shareApkOffline, cEmerald, cBg) {
            shareApkOffline()
        })
        shareCard.addView(makeBtn(strings.runSimulation, cAmber, cBg) {
            val rep = MeshSimulator.runMultiHopSimulation(app.repository)
            app.transportManager.notifyInventoryChanged()
            toast("Synced ${rep.acceptedNew}/${rep.packetsInjected} packets • Tampered rejected=${rep.tamperedRejected}")
            renderCurrentTab()
        })
        contentContainer.addView(shareCard)

        val idCard = makeCard(cSurface)
        idCard.addView(makeText("Node Identity (Ed25519 + X25519)", 14f, cText, bold = true))
        idCard.addView(makeText("Short ID: ${id.shortIdHex} • Key: ${id.fullPubKeyHex.take(24)}...", 11f, cCyan, mono = true))
        idCard.addView(makeSmallBtn("Rotate Ephemeral Keypair", cCard, cText) {
            app.repository.rotateIdentity(id.alias)
            toast("Identity rotated")
            renderCurrentTab()
        })
        contentContainer.addView(idCard)

        // Optical QR Bridge
        val qrCard = makeCard(cSurface)
        qrCard.addView(makeText(strings.qrBridge, 14f, cText, bold = true))
        if (packets.isNotEmpty()) {
            qrCard.addView(makeSmallBtn("Encode Latest Packet to Base45/Zlib QR", cAmber, cBg) {
                exportedQrText = OpticalQrBridge.encodePacketToQrString(packets.first().packet)
                renderCurrentTab()
            })
        }
        exportedQrText?.let { qr ->
            qrCard.addView(makeText(qr, 11f, cAmber, mono = true))
        }
        val qrInput = EditText(this).apply {
            hint = "Paste BATO1:... QR String"
            setHintTextColor(cMuted)
            setTextColor(cText)
            background = roundedBg(cCard, 8)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        qrCard.addView(qrInput)
        qrCard.addView(makeSmallBtn("Verify & Import QR Packet", cEmerald, cBg) {
            val pkt = OpticalQrBridge.decodeQrStringToPacket(qrInput.text.toString())
            if (pkt == null) {
                toast("Invalid BatoMesh QR")
            } else {
                val res = app.repository.ingestPacket(pkt, "OPTICAL_QR", incrementHopOnRelay = true)
                toast("QR Import: $res")
                renderCurrentTab()
            }
        })
        contentContainer.addView(qrCard)

        contentContainer.addView(makeText("BLE Peers (${peers.size})", 15f, cText, bold = true))
        peers.values.forEach { p ->
            val pc = makeCard(cSurface)
            pc.addView(makeText("${p.address} • RSSI: ${p.rssi} dBm", 13f, cText, bold = true))
            pc.addView(makeText("Inv: ${p.beacon?.inventoryHashHex ?: "n/a"} • Cached: ${p.beacon?.cachedCount ?: 0}", 11f, cMuted, mono = true))
            contentContainer.addView(pc)
        }

        contentContainer.addView(makeText("Wire Inspector (${packets.size})", 15f, cText, bold = true))
        packets.take(10).forEach { sp ->
            val pkt = sp.packet
            val wire = BatoWireCodec.encode(pkt)
            val sigOk = BatoCrypto.verifyPacketSignature(pkt)
            val wc = makeCard(cSurface)
            wc.addView(makeText("${pkt.packetType.name} • ${wire.size}B • hops=${pkt.hopCount}/${pkt.maxHops} • via=${sp.receivedVia}", 12f, cText, bold = true))
            wc.addView(makeText("ID: ${pkt.packetIdHex} • Sig: ${if (sigOk) "VALID" else "INVALID"}", 11f, cCyan, mono = true))
            wc.addView(makeText("HEX: ${wire.take(20).joinToString("") { "%02x".format(it) }}...", 10f, cMuted, mono = true))
            contentContainer.addView(wc)
        }
    }

    private fun shareApkOffline() {
        runCatching {
            val sourceApk = File(applicationInfo.sourceDir)
            val exportDir = File(cacheDir, "exports").apply { mkdirs() }
            val exportApk = File(exportDir, "BatoMesh-v1.1.0.apk")
            sourceApk.copyTo(exportApk, overwrite = true)
            val uri = FileProvider.getUriForFile(this, "np.org.batomesh.fileprovider", exportApk)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "BatoMesh Offline Mesh APK")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Share BatoMesh APK Offline"))
        }.onFailure {
            toast("APK share error: ${it.message}")
        }
    }

    // --- UI Helpers ---
    private fun makeCard(bgColor: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), cBorder)
        }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(5), 0, dp(7)) }
    }

    private fun makeText(
        str: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        mono: Boolean = false
    ): TextView = TextView(this).apply {
        text = str
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT_BOLD)
        if (mono) typeface = Typeface.MONOSPACE
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun makeBtn(label: String, bg: Int, fg: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fg)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = roundedBg(bg, 10)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
            setOnClickListener { onClick() }
        }

    private fun makeSmallBtn(label: String, bg: Int, fg: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setTextColor(fg)
            background = roundedBg(bg, 8)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(6), 0) }
            setOnClickListener { onClick() }
        }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
