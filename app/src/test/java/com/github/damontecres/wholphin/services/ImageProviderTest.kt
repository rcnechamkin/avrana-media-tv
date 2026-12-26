package com.github.damontecres.wholphin.services

import android.net.Uri
import com.github.damontecres.wholphin.data.JellyfinServerDao
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.services.tvprovider.ImageProvider
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidTest
@Config(application = HiltTestApplication::class, sdk = [34])
@RunWith(RobolectricTestRunner::class)
class ImageProviderTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var serverDao: JellyfinServerDao

    private val requested = CountDownLatch(1)
    private val http =
        FakeHttp {
            requested.countDown()
            FakeAnswer(404, "".toResponseBody())
        }
    private lateinit var provider: ImageProvider

    @Before
    fun setup() {
        hiltRule.inject()
        provider =
            Robolectric
                .buildContentProvider(ImageProvider::class.java)
                .create()
                .get()
                .apply { client = http.client }
    }

    private fun saveServer(url: String) = serverDao.addServer(JellyfinServer(UUID.randomUUID(), "server", url, null))

    private fun assertRefused(uri: Uri) {
        Assert.assertThrows(FileNotFoundException::class.java) { provider.openFile(uri, "r") }
        Assert.assertEquals(emptyList<String>(), http.requests)
    }

    @Test
    fun `Refuses a uri without src`() {
        saveServer("http://tv.example:8096")
        assertRefused(Uri.parse("content://net.example.ImageProvider?v=1"))
    }

    @Test
    fun `Refuses an address that isn't on a saved server`() {
        saveServer("http://tv.example:8096")
        assertRefused(ImageProvider.getImageUri("http://192.168.1.1/admin"))
        assertRefused(ImageProvider.getImageUri(IMAGE.replace("tv.", "other.")))
    }

    @Test
    fun `Refuses everything without a saved server`() {
        assertRefused(ImageProvider.getImageUri(IMAGE))
    }

    @Test
    fun `Loads an image of any saved server`() {
        saveServer("https://other.example")
        saveServer("http://tv.example:8096")
        provider.openFile(ImageProvider.getImageUri(IMAGE), "r").use {
            Assert.assertTrue(requested.await(10, TimeUnit.SECONDS))
        }
        Assert.assertEquals(listOf(IMAGE), http.requests)
    }

    companion object {
        private const val IMAGE = "http://tv.example:8096/Items/0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0/Images/Primary?quality=96"
    }
}
