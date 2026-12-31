package com.callrecorder.helper

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.Direction
import com.callrecorder.core.Recording
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * File d'attente du Helper sur disque plein ou après un arrêt du processus : un audio non remis n'est jamais perdu.
 * Données inventées.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FileAttenteTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val dir get() = AppLink.pendingDir(context)

    /** L'application : garde les fichiers reçus et ignore une remise répétée, comme `Inbox`. */
    private class FakeApp {
        val files = mutableMapOf<String, ByteArray>()
        val library = mutableMapOf<String, Recording>()
        val audios = mutableMapOf<String, ByteArray>()
        var inserts = 0
        var refuse = false
        var sendFailure: IOException? = null
        val port = AppLink.Port(
            trusted = { true },
            send = { _, file, name ->
                sendFailure?.let { throw it }
                files[name] = file.readBytes()
            },
            insert = { _, json ->
                if (refuse) error("refusé")
                val rec = Recording.fromJson(JSONObject(json))
                inserts++
                if (rec.id !in library) {
                    audios[rec.id] = files.getValue("${rec.id}.m4a")
                    library[rec.id] = rec
                }
            },
        )
    }

    private class Arret : Error()

    private val app = FakeApp()

    @Before fun setUp() = restart()

    @After fun tearDown() = AppLink.restart()

    /** Nouveau processus : la mémoire est perdue, l'application et le disque restent. */
    private fun restart() {
        AppLink.restart()
        AppLink.port = app.port
        AppLink.readDurationMs = { if (it.readText().startsWith("audio")) 5_000 else null }
    }

    private fun rec(id: String) = Recording(
        id = id, fileName = "Call_$id.m4a", startedAt = 1_000_000, durationMs = 5_000,
        direction = Direction.OUTGOING, number = "0199000001",
    )

    private fun part(startedAt: Long = 1_000_000, text: String = "audio $startedAt") =
        File(dir, "recording_$startedAt.m4a.part").apply { writeText(text) }

    private fun enqueue(id: String, startedAt: Long = 1_000_000) =
        AppLink.enqueue(context, rec(id), part(startedAt), byteArrayOf(1, 2, 3))

    private fun diskFull() {
        AppLink.openOutput = { file ->
            val real = file.outputStream()
            object : OutputStream() {
                override fun write(b: Int) {
                    real.write(b)
                    throw IOException("write failed: ENOSPC (No space left on device)")
                }

                override fun close() = real.close()
            }
        }
    }

    private fun diskFreed() {
        AppLink.openOutput = { it.outputStream() }
    }

    private fun age() = dir.listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - 7 * 3_600_000L) }

    private fun assertEmptyQueue() = assertEquals(emptyList<String>(), dir.list()!!.toList())

    @Test fun disquePleinPuisLibere() {
        diskFull()
        enqueue("a")

        assertEquals("l'audio attend", 1, AppLink.pendingCount(context))
        assertEquals("aucune fiche tronquée", listOf("a.m4a"), dir.list()!!.toList())
        assertEquals("toujours plein", 0, AppLink.deliver(context))
        assertEquals("audio 1000000", File(dir, "a.m4a").readText())

        diskFreed()
        assertEquals(1, AppLink.deliver(context))
        assertEquals("0199000001", app.library.getValue("a").number)
        assertEquals(Direction.OUTGOING, app.library.getValue("a").direction)
        assertEmptyQueue()
    }

    @Test fun disquePleinPuisProcessusMort() {
        diskFull()
        enqueue("a")
        restart()
        val end = 1_700_000_000_000
        File(dir, "a.m4a").setLastModified(end)

        assertEquals(1, AppLink.deliver(context))

        val got = app.library.getValue("a")
        assertNull("aucun numéro inventé", got.number)
        assertEquals(Direction.UNKNOWN, got.direction)
        assertEquals("Recovered call", got.contactName)
        assertEquals(5_000, got.durationMs)
        assertEquals(end - 5_000, got.startedAt)
        assertEquals("audio 1000000".length.toLong(), got.sizeBytes)
        assertEmptyQueue()
    }

    @Test fun deuxAppelsQuiSeSuivent() {
        diskFull()
        enqueue("a", 1_000_000)
        AppLink.deliver(context)
        diskFreed()
        enqueue("b", 2_000_000)

        assertEquals(2, AppLink.deliver(context))
        assertArrayEquals("audio 1000000".toByteArray(), app.audios["a"])
        assertArrayEquals("audio 2000000".toByteArray(), app.audios["b"])
        assertEmptyQueue()
    }

    @Test fun arretAChaqueEtapeDeLaMiseEnFile() {
        for (step in listOf("fiche-partielle", "draft", "wave", "audio", "card")) {
            app.library.clear()
            app.audios.clear()
            restart()
            if (step == "fiche-partielle") {
                AppLink.openOutput = { file -> file.writeText("{\"id\":"); throw Arret() }
            }
            AppLink.checkpoint = { if (it == step) throw Arret() }
            assertTrue("arrêt attendu à $step", runCatching { enqueue("a") }.exceptionOrNull() is Arret)

            restart()
            age()
            AppLink.cleanup(context)
            AppLink.deliver(context)

            assertEquals("un seul enregistrement ($step)", 1, app.library.size)
            assertArrayEquals(step, "audio 1000000".toByteArray(), app.audios.values.single())
            assertEquals("plus rien en attente ($step)", emptyList<String>(), dir.list()!!.toList())
        }
    }

    @Test fun arretAChaqueEtapeDeLaRemise() {
        for (step in listOf("sent", "inserted", "audio-deleted", "wave-deleted")) {
            app.library.clear()
            app.inserts = 0
            restart()
            enqueue("a")
            AppLink.checkpoint = { if (it == step) throw Arret() }
            assertTrue("arrêt attendu à $step", runCatching { AppLink.deliver(context) }.exceptionOrNull() is Arret)

            restart()
            AppLink.deliver(context)

            assertEquals("pas de doublon ($step)", setOf("a"), app.library.keys)
            assertEquals("fiche complète ($step)", "0199000001", app.library.getValue("a").number)
            assertEquals("plus rien en attente ($step)", emptyList<String>(), dir.list()!!.toList())
        }
    }

    @Test fun applicationQuiRefuse() {
        app.refuse = true
        enqueue("a")
        assertEquals(0, AppLink.deliver(context))
        assertEquals(1, AppLink.pendingCount(context))

        app.refuse = false
        assertEquals(1, AppLink.deliver(context))
        assertEquals(1, app.inserts)
        assertEmptyQueue()
    }

    @Test fun ficheAbimeeReconstruiteSansEffacerLAudio() {
        for (content in listOf("", "{\"id\":\"a\",\"fi")) {
            app.library.clear()
            File(dir, "a.m4a").writeText("audio abime")
            File(dir, "a.json").writeText(content)

            assertEquals(1, AppLink.deliver(context))
            assertArrayEquals("audio abime".toByteArray(), app.audios["a"])
            app.audios.clear()
            assertEmptyQueue()
        }
    }

    @Test fun audioVideGardeSansBloquerLaFile() {
        File(dir, "vide.m4a").createNewFile()
        enqueue("a")

        assertEquals(1, AppLink.deliver(context))
        assertEquals(setOf("a"), app.library.keys)
        assertEquals(listOf("vide.m4a"), dir.list()!!.toList())
        assertEquals(0, AppLink.pendingCount(context))
    }

    @Test fun audioIllisibleRemisSansDuree() {
        File(dir, "a.m4a").writeText("???")

        assertEquals(1, AppLink.deliver(context))
        assertEquals(0, app.library.getValue("a").durationMs)
    }

    @Test fun ficheEtRenommageEnEchecEnsemble() {
        diskFull()
        val audio = part()
        // Un dossier au nom de l'audio fait échouer le renommage.
        val block = File(dir, "a.m4a").apply { mkdirs(); resolve("x").writeText("") }
        AppLink.enqueue(context, rec("a"), audio, null)
        assertTrue(audio.exists())
        assertEquals("il attend toujours", 1, AppLink.pendingCount(context))

        block.deleteRecursively()
        diskFreed()
        age()
        AppLink.cleanup(context)
        AppLink.deliver(context)

        assertEquals(setOf("a"), app.library.keys)
        assertEquals("0199000001", app.library.getValue("a").number)
        assertEmptyQueue()
    }

    @Test fun manqueDePlaceConnuSeulementSurEnospc() {
        diskFull()
        enqueue("a")
        assertTrue(AppLink.lacksSpace)

        diskFreed()
        app.refuse = true
        AppLink.deliver(context)
        assertFalse("la fiche s'écrit : la place n'est plus en cause", AppLink.lacksSpace)

        app.refuse = false
        app.sendFailure = IOException("write failed: ENOSPC (No space left on device)")
        AppLink.deliver(context)
        assertTrue(AppLink.lacksSpace)

        app.sendFailure = IOException("Broken pipe")
        AppLink.restart()
        AppLink.port = app.port
        AppLink.deliver(context)
        assertFalse(AppLink.lacksSpace)
    }

    @Test fun resteLisibleRecupereAvecSonHeureDeDebut() {
        part(1_700_000_000_000, "audio entier")
        part(1_700_000_100_000, "coupé")
        age()

        AppLink.cleanup(context)
        AppLink.deliver(context)

        assertEquals(1_700_000_000_000, app.library.values.single().startedAt)
        assertEquals("illisible encore gardé", listOf("recording_1700000100000.m4a.part"), dir.list()!!.toList())
    }
}
