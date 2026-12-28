package com.kittyprint.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime
import java.util.UUID

data class PrinterDevice(val name: String, val address: String, val rssi: Int?, val likely: Boolean, val bonded: Boolean)
data class LinkState(val message: String = "Not connected", val address: String? = null, val name: String? = null, val ready: Boolean = false, val mtu: Int = 23, val services: List<String> = emptyList())
data class Transfer(val active: Boolean = false, val progress: Float = 0f, val message: String = "")
@SuppressLint("MissingPermission")
class BlePrinter(private val context: Context, private val scope: CoroutineScope) {
    companion object {
        val SERVICE = UUID.fromString("49535343-fe7d-4ae5-8fa9-9fafd205e455")
        val TX = UUID.fromString("49535343-8841-43f4-a8d4-ecbe34729bb3")
        val RX = UUID.fromString("49535343-1e4d-4bd9-ba61-23c647249616")
        val ALT = UUID.fromString("49535343-6daa-4d02-abf6-19569aca69fe")
        val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val adapter get() = context.getSystemService(BluetoothManager::class.java).adapter
    val devices = MutableStateFlow<List<PrinterDevice>>(emptyList())
    val state = MutableStateFlow(LinkState())
    val scanning = MutableStateFlow(false)
    val logs = MutableStateFlow<List<String>>(emptyList())
    val transfer = MutableStateFlow(Transfer())
    val status = MutableStateFlow<Map<String,String>>(emptyMap())
    private var scanJob: Job? = null
    private var reconnectJob: Job? = null
    private var printJob: Job? = null
    private var session: Session? = null
    private var selected: String? = null
    private var autoReconnect = true
    private val lock = Mutex()
    private var responseBuffer = byteArrayOf()
    private fun log(s: String) { logs.update { (it + "${LocalTime.now().toString().take(12)}  $s").takeLast(1200) } }
    fun clearLogs() { logs.value=emptyList() }
    fun setReconnect(enabled: Boolean) { autoReconnect=enabled; if(!enabled) reconnectJob?.cancel() }
    fun scan() {
        stopScan()
        try {
            val a=adapter ?: error("Bluetooth is not available")
            check(a.isEnabled) { "Turn on Bluetooth in Android settings" }
            val scanner=a.bluetoothLeScanner ?: error("Bluetooth scanner unavailable")
            devices.value=a.bondedDevices.map { PrinterDevice(it.name ?: "Bonded device",it.address,null,likely(it.name),true) }
            scanner.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scanCallback)
            scanning.value=true; log("Scanning for BLE devices")
            scanJob=scope.launch { delay(12000); stopScan() }
        } catch(e: Exception) { log("Scan: ${e.message}"); state.value=state.value.copy(message=e.message ?: "Scan failed") }
    }
    private fun likely(name: String?)=listOf("cylo","yhk","printer","walkprint","cchw").any { name?.contains(it,true)==true }
    private val scanCallback=object: ScanCallback() {
        override fun onScanResult(callbackType: Int,result: ScanResult) {
            val d=result.device
            val n=result.scanRecord?.deviceName ?: d.name ?: "Unnamed BLE device"
            val item=PrinterDevice(n,d.address,result.rssi,likely(n)||result.scanRecord?.serviceUuids?.contains(ParcelUuid(SERVICE))==true,d.bondState==BluetoothDevice.BOND_BONDED)
            devices.update { (it.filterNot { old -> old.address==item.address } + item).sortedWith(compareByDescending<PrinterDevice>{ it.likely }.thenByDescending { it.rssi ?: -100 }) }
        }
        override fun onScanFailed(errorCode: Int) { scanning.value=false; log("BLE scan error $errorCode") }
    }
    fun stopScan() { scanJob?.cancel(); scanJob=null; if(scanning.value) runCatching { adapter.bluetoothLeScanner?.stopScan(scanCallback) }; scanning.value=false }
    fun bond(address: String) { runCatching { adapter.getRemoteDevice(address).createBond() }.onSuccess { log("Bond request: $it") }.onFailure { log("Bond: ${it.message}") } }
    fun connect(address: String) {
        if(transfer.value.active) return
        selected=address; reconnectJob?.cancel(); stopScan()
        scope.launch { lock.withLock { runCatching { connectInternal(address) }.onFailure { fail(it) } } }
    }
    fun disconnect() {
        selected=null; reconnectJob?.cancel(); printJob?.cancel(); stopScan()
        session?.close(); session=null
        state.value=LinkState(); log("Disconnected by user")
    }
    private fun fail(e: Throwable) {
        if(e is CancellationException) return
        log("Error: ${e.message}")
        session?.close(); session=null
        state.value=state.value.copy(ready=false,message=e.message ?: "Bluetooth error")
    }
    private fun scheduleReconnect(address: String) {
        if(!autoReconnect || selected!=address || transfer.value.active) return
        reconnectJob?.cancel()
        reconnectJob=scope.launch {
            for (attempt in 1..3) {
                delay(attempt*2000L)
                if(selected!=address || !autoReconnect) break
                val ok=lock.withLock { if(state.value.ready) true else runCatching { connectInternal(address) }.onFailure { fail(it) }.isSuccess }
                if(ok) break
            }
        }
    }
    private suspend fun connectInternal(address: String) {
        if(state.value.ready && state.value.address==address && session!=null) return
        session?.close(); status.value=emptyMap(); responseBuffer=byteArrayOf()
        val d=adapter.getRemoteDevice(address)
        state.value=LinkState("Connecting…",address,d.name ?: "Printer")
        val s=Session(address); session=s
        try {
            s.gatt=d.connectGatt(context,false,s.callback,BluetoothDevice.TRANSPORT_LE) ?: error("Cannot start GATT connection")
            withTimeout(15000) { s.connected.await() }
            state.value=state.value.copy(message="Discovering services…")
            check(s.gatt!!.discoverServices()) { "Service discovery could not start" }
            withTimeout(15000) { s.discovered.await() }
            val g=s.gatt!!
            val list=g.services.flatMap { service -> listOf("Service ${service.uuid}") + service.characteristics.map { "  ${it.uuid}  [${properties(it.properties)}]" } }
            state.value=state.value.copy(services=list)
            list.forEach { log(it) }
            val service=g.getService(SERVICE) ?: error("ISSC UART service not found on this device")
            s.tx=(service.getCharacteristic(TX) ?: service.getCharacteristic(ALT)) ?: error("No supported write characteristic")
            s.rx=service.getCharacteristic(RX)
            check(s.tx!!.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0) { "Characteristic is not writable" }
            if(g.requestMtu(247)) {
                // ATT negotiation is optional; a late callback cannot change packet bounds mid-write.
                val m=withTimeoutOrNull(5000) { s.mtu.await() } ?: 23
                state.value=state.value.copy(mtu=m.coerceAtLeast(23))
            }
            val rx=s.rx
            if(rx!=null && rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0) {
                val descriptor=rx.getDescriptor(CCCD)
                if(descriptor!=null && g.setCharacteristicNotification(rx,true)) {
                    val ok=if(Build.VERSION.SDK_INT>=33) g.writeDescriptor(descriptor,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==BluetoothStatusCodes.SUCCESS
                    else { descriptor.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(descriptor) }
                    if(ok) {
                        val result=withTimeoutOrNull(5000) { s.subscribed.await() }
                        log(if(result==true) "Notifications subscribed" else "Notification subscription failed or timed out")
                    }
                }
            }
            check(session===s && !s.dead) { "Printer disconnected during setup" }
            state.value=state.value.copy(ready=true,message="Connected")
            log("Ready; MTU ${state.value.mtu}; TX ${s.tx!!.uuid}")
        } catch(e: Throwable) {
            s.close()
            if(session===s) session=null
            throw e
        }
    }
    private fun properties(p: Int)=listOf(2 to "READ",8 to "WRITE",4 to "WRITE NO RESPONSE",16 to "NOTIFY",32 to "INDICATE").filter { p and it.first!=0 }.joinToString(" | ") { it.second }
    private fun receive(data: ByteArray) {
        log("RX ${Commands.hex(data)}  ${Commands.ascii(data)}")
        responseBuffer=(responseBuffer+data).takeLast(1024).toByteArray()
        Commands.statusFields(responseBuffer).takeIf { it.isNotEmpty() }?.let { status.value=it }
    }
    private inner class Session(val address: String) {
        var gatt: BluetoothGatt?=null
        var tx: BluetoothGattCharacteristic?=null
        var rx: BluetoothGattCharacteristic?=null
        var dead=false
        val connected=CompletableDeferred<Unit>()
        val discovered=CompletableDeferred<Unit>()
        val mtu=CompletableDeferred<Int>()
        val subscribed=CompletableDeferred<Boolean>()
        var write: CompletableDeferred<Int>?=null
        fun close() { dead=true; val e=IllegalStateException("Connection closed"); connected.completeExceptionally(e); discovered.completeExceptionally(e); mtu.complete(23); subscribed.complete(false); write?.completeExceptionally(e); runCatching { gatt?.disconnect(); gatt?.close() }; gatt=null }
        val callback=object: BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt,s: Int,newState: Int) {
                scope.launch {
                    if(session!==this@Session || dead) return@launch
                    log("GATT state=$newState status=$s")
                    if(s==BluetoothGatt.GATT_SUCCESS && newState==BluetoothProfile.STATE_CONNECTED) connected.complete(Unit)
                    else {
                        close(); if(session===this@Session) session=null
                        state.value=state.value.copy(ready=false,message="Disconnected (GATT $s)")
                        scheduleReconnect(address)
                    }
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt,s: Int) { if(s==BluetoothGatt.GATT_SUCCESS) discovered.complete(Unit) else discovered.completeExceptionally(IllegalStateException("Service discovery error $s")) }
            override fun onMtuChanged(g: BluetoothGatt,m: Int,s: Int) { mtu.complete(if(s==BluetoothGatt.GATT_SUCCESS) m else 23) }
            override fun onDescriptorWrite(g: BluetoothGatt,d: BluetoothGattDescriptor,s: Int) { if(d.uuid==CCCD) subscribed.complete(s==BluetoothGatt.GATT_SUCCESS) }
            override fun onCharacteristicWrite(g: BluetoothGatt,c: BluetoothGattCharacteristic,s: Int) { if(c.uuid==tx?.uuid) write?.complete(s) }
            override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic,data: ByteArray) { scope.launch { if(session===this@Session) receive(data) } }
            @Deprecated("Legacy callback") override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic) { val data=c.value?.copyOf() ?: return; scope.launch { if(session===this@Session) receive(data) } }
            override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,data: ByteArray,s: Int) { if(s==0) scope.launch { if(session===this@Session) receive(data) } }
            @Deprecated("Legacy callback") override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,s: Int) { if(s==0) { val data=c.value?.copyOf() ?: return; scope.launch { if(session===this@Session) receive(data) } } }
        }
        suspend fun send(bytes: ByteArray, settings: PrintSettings) {
            val g=gatt ?: error("Printer disconnected")
            val c=tx ?: error("No write characteristic")
            val withResponse=settings.response && c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE!=0
            val noResponse=c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE!=0
            val type=if(withResponse || !noResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            for(packet in Commands.packets(bytes,settings.packetSize,state.value.mtu)) {
                currentCoroutineContext().ensureActive()
                check(!dead && session===this) { "Printer disconnected" }
                val done=CompletableDeferred<Int>(); write=done
                val accepted=if(Build.VERSION.SDK_INT>=33) g.writeCharacteristic(c,packet,type)==BluetoothStatusCodes.SUCCESS else { c.writeType=type; c.value=packet; g.writeCharacteristic(c) }
                check(accepted) { "Bluetooth write queue rejected packet; reconnect and reduce speed" }
                val result=withTimeout(8000) { done.await() }
                write=null
                check(result==BluetoothGatt.GATT_SUCCESS) { "GATT write failed ($result)" }
                delay(settings.packetDelay.coerceIn(5,1000).toLong())
            }
        }
    }
    fun readNotify() {
        if(transfer.value.active) return
        val s=session ?: return
        val rx=s.rx ?: return
        runCatching { check(s.gatt?.readCharacteristic(rx)==true) { "Read request rejected" } }.onFailure { log("Read: ${it.message}") }
    }
    fun print(rasters: List<Raster>, settings: PrintSettings, onSuccess: ()->Unit = {}) {
        val total=rasters.sumOf { it.height }.coerceAtLeast(1)
        launchTransfer(settings) { s ->
            var rows=0
            for(r in rasters) for(f in Commands.frames(r,settings)) {
                s.send(f.bytes,settings); if(f.pause>0) delay(f.pause)
                rows+=f.rows
                transfer.value=Transfer(true,rows.toFloat()/total,"Sent $rows / $total rows")
            }
            onSuccess()
        }
    }
    fun raw(bytes: ByteArray,settings: PrintSettings) {
        launchTransfer(settings) { s -> responseBuffer=byteArrayOf(); status.value=emptyMap(); log("TX ${Commands.hex(bytes)}"); s.send(bytes,settings); delay(500) }
    }
    private fun launchTransfer(settings: PrintSettings, work: suspend (Session)->Unit) {
        if(printJob?.isActive==true || transfer.value.active) return
        transfer.value=Transfer(true,0f,"Preparing connection…")
        printJob=scope.launch {
            try {
                lock.withLock {
                    val address=selected ?: state.value.address ?: error("Select a printer first")
                    if(!state.value.ready) connectInternal(address)
                    val s=session ?: error("No connection")
                    log("Transfer started; packet ${settings.packetSize}, delay ${settings.packetDelay} ms, response ${settings.response}")
                    work(s)
                    transfer.value=Transfer(false,1f,"Data sent — check the paper for output")
                    log("Transfer finished (not physical confirmation)")
                }
            } catch(e: TimeoutCancellationException) {
                session?.close(); session=null; state.value=state.value.copy(ready=false,message="Transmission timed out")
                transfer.value=Transfer(false,0f,"Bluetooth timed out — reconnect and try slower settings")
                log("Transmission timeout")
            } catch(e: CancellationException) {
                // Discard a potentially partial raster command by closing the link.
                session?.close(); session=null; state.value=state.value.copy(ready=false,message="Reconnect before printing")
                transfer.value=Transfer(false,0f,"Cancelled; some data may already have printed")
                log("Transfer cancelled")
            } catch(e: Exception) {
                fail(e); transfer.value=Transfer(false,0f,e.message ?: "Transfer failed")
            }
        }
    }
    fun cancel() { printJob?.cancel() }
}
