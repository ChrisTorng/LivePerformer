package tw.idv.christorng.liveperformer.desktop

import java.io.File
import java.nio.charset.StandardCharsets

/** JNI owns one synth and one WASAPI output stream, with independent 16-channel groups. */
class WindowsSynth : AutoCloseable {
    private var handle = 0L
    val isOpen get() = handle != 0L

    fun open(audio: Boolean = true) {
        check(!isOpen)
        val dir = File(WindowsSynth::class.java.protectionDomain.codeSource.location.toURI()).parentFile
        val assets = File(System.getProperty("liveperformer.native.dir",dir.absolutePath))
        val library=File(assets,"liveperformer_windows.dll")
        require(library.isFile) { "找不到原生音訊 DLL：$library" }
        System.load(library.absolutePath)
        val font = File(assets,"GeneralUser-GS.sf2")
        require(font.isFile) { "找不到 GeneralUser-GS.sf2" }
        handle = create(font.absolutePath.toByteArray(StandardCharsets.UTF_8),48000,128,audio)
        check(isOpen) { "無法啟動 FluidSynth WASAPI 音訊" }
    }
    fun gain(value:Float) { check(isOpen); setGain(handle,value.coerceIn(0f,1.5f)) }
    private external fun setGain(handle:Long,value:Float)
    fun channel(index: Int): Channel {
        require(index in 0..31)
        return Channel(index)
    }
    inner class Channel(private val index: Int) {
        private fun send(type: Int,a: Int,b: Int) {
            check(isOpen)
            check(event(handle,index,type,a,b)) { "FluidSynth MIDI 事件失敗" }
        }
        fun noteOn(note: Int, velocity: Int) = send(0,note,velocity)
        fun noteOff(note: Int) = send(1,note,0)
        fun controlChange(cc: Int,value: Int) = send(2,cc,value)
        fun programChange(bank: Int,program: Int) = send(3,bank,program)
        fun allSoundsOff() = send(4,0,0)
        fun pitchBend(lsb: Int, msb: Int) = send(5,lsb,msb)
    }
    override fun close() {
        val h=handle
        handle=0
        if(h!=0L) destroy(h)
    }
    fun verifyRenderedSound(): Boolean {
        check(isOpen)
        return renderCheck(handle)
    }
    private external fun renderCheck(handle: Long): Boolean
    private external fun create(path: ByteArray, rate: Int, period: Int, audio: Boolean): Long
    private external fun event(handle: Long, channel: Int, type: Int, a: Int, b: Int): Boolean
    private external fun destroy(handle: Long)
}
