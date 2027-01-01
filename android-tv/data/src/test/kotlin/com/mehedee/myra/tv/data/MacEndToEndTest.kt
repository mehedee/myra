package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.data.library.TitleOrder
import com.mehedee.myra.tv.data.receive.Transfer
import com.mehedee.myra.tv.data.receive.TvReceiver
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The other half of the Mac's TVEndToEndTests. MYRA_TV_E2E_CODE_FILE names a file to write the code to;
 * without it the test is skipped. It waits for one library and prints no title and no address.
 */
@RunWith(RobolectricTestRunner::class)
class MacEndToEndTest {
  @Test fun theRealMacCodeSendsALibrary() {
    val codeFile = System.getenv("MYRA_TV_E2E_CODE_FILE")
    assumeTrue(codeFile != null)
    val test = TestLibrary()
    val receiver = TvReceiver(test.library, MemoryMacs(), UUID.randomUUID().toString(), { "Sony" }, { "127.0.0.1" })
    try {
      receiver.start()
      receiver.startPairing()
      File(codeFile).writeText(receiver.state.value.code!!)
      val end = System.currentTimeMillis() + 240_000
      while (!(receiver.state.value.transfer is Transfer.Received && runBlocking { test.library.personalImported() })) {
        assertTrue("No library came: ${receiver.state.value.transfer}", System.currentTimeMillis() < end)
        Thread.sleep(200)
      }
      // The Mac asks for the state once more.
      Thread.sleep(2_000)
      runBlocking {
        test.store.read { library ->
          println("E2E ${library.info.titles} titles, ${library.info.files} files, ${library.file.length()} bytes")
          val channels = library.channels()
          fun time(name: String, block: () -> Any?) = println("E2E $name ${measureTimeMillis { block() }} ms")
          time("channels") { library.channels() }
          time("newest") { library.newest(20) }
          for (channel in channels) for (order in TitleOrder.entries) {
            time("channel ${channel.id} $order, ${channel.titles} titles") { assertTrue(library.channelPage(channel.id, order, null, 0, 60).isNotEmpty() || channel.titles == 0) }
            time("channel ${channel.id} $order end") { library.channelPage(channel.id, order, null, maxOf(0, channel.titles - 60), 60) }
          }
          for (text in listOf("du", "the", "star")) time("search $text") { library.search(text, 60) }
          val some = library.newest(200)
          time("200 titles in full") { some.forEach { assertTrue(library.title(it.id)!!.versions.isNotEmpty()) } }
        }
      }
    } finally {
      receiver.stop()
    }
  }
}
