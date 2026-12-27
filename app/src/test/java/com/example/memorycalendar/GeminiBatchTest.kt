package com.example.memorycalendar

import java.io.File
import java.time.Instant
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiBatchTest {
    @Test fun uploadsSubmitsPollsAndStreamsGoogleJsonLines() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().addHeader("X-Goog-Upload-URL", server.url("/resume")))
            server.enqueue(response("""{"file":{"name":"files/input"}}"""))
            server.enqueue(response("""{"name":"batches/job"}"""))
            server.enqueue(response("""{"metadata":{"state":"JOB_STATE_RUNNING"}}"""))
            server.enqueue(response("""{"metadata":{"state":"JOB_STATE_SUCCEEDED"},"response":{"responsesFile":"files/output"}}"""))
            val row = """{"key":"2026-12-01","response":{"candidates":[{"content":{"parts":[{"text":"内部思考","thought":true},{"text":"一起散步的下午"},{"inlineData":{"mimeType":"image/png","data":"aW1hZ2U="}}]}}]}}"""
            server.enqueue(response(row + "\n" + """{"key":"2026-12-02","error":{"code":3}}""" + "\n"))
            val client = GeminiBatchClient("test-only", server.url("/"))
            val input = File.createTempFile("memory-batch", ".jsonl")
            try {
                input.writeText(batchRequestLine("2026-12-01", "cGhvdG8=") + "\n")
                assertEquals("files/input", client.upload(input, "test-batch"))
                val job = client.submit("files/input", "test-batch")
                assertEquals("batches/job", job)
                assertEquals(GoogleBatchStatus("JOB_STATE_RUNNING", null), client.status(job))
                val complete = client.status(job)
                assertEquals(GoogleBatchStatus("JOB_STATE_SUCCEEDED", "files/output"), complete)
                val images = mutableListOf<GoogleBatchImage>()
                client.download(requireNotNull(complete.resultFile)) { reader ->
                    images.addAll(reader.readLines().mapNotNull(::decodeBatchImage))
                }
                assertEquals(listOf(GoogleBatchImage("2026-12-01", "aW1hZ2U=", "一起散步的下午")), images)
                val upload = server.takeRequest()
                assertEquals("/upload/v1beta/files", upload.path)
                assertEquals("test-only", upload.getHeader("x-goog-api-key"))
                val data = server.takeRequest()
                assertEquals("upload, finalize", data.getHeader("X-Goog-Upload-Command"))
                assertNull(data.getHeader("x-goog-api-key"))
                val request = JSONObject(data.body.readUtf8().trim())
                assertEquals("2026-12-01", request.getString("key"))
                val body = request.getJSONObject("request")
                assertEquals("2K", body.getJSONObject("generationConfig").getJSONObject("imageConfig").getString("imageSize"))
                assertEquals("image/jpeg", body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                    .getJSONObject(1).getJSONObject("inlineData").getString("mimeType"))
                val submitted = server.takeRequest()
                assertEquals("/v1beta/models/$BATCH_MODEL:batchGenerateContent", submitted.path)
                assertEquals("files/input", JSONObject(submitted.body.readUtf8()).getJSONObject("batch")
                    .getJSONObject("input_config").getString("file_name"))
                assertEquals("/v1beta/batches/job", server.takeRequest().path)
                assertEquals("/v1beta/batches/job", server.takeRequest().path)
                assertEquals("/download/v1beta/files/output:download?alt=media", server.takeRequest().path)
            } finally {
                input.delete()
            }
        }
    }

    @Test fun findsPreviouslySubmittedJobWithoutPostingItAgain() {
        MockWebServer().use { server ->
            server.enqueue(response("""{"operations":[{"name":"batches/existing","metadata":{"displayName":"saved"}}]}"""))
            val client = GeminiBatchClient("test-only", server.url("/"))
            assertEquals("batches/existing", client.findJob("saved"))
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertFalse(request.path.orEmpty().contains("batchGenerateContent"))
        }
    }

    @Test fun readsOperationProgressAndTimestamps() {
        MockWebServer().use { server ->
            server.enqueue(response("""
                {
                  "name": "batches/job",
                  "metadata": {
                    "@type": "type.googleapis.com/google.ai.generativelanguage.v1main.GenerateContentBatch",
                    "state": "BATCH_STATE_RUNNING",
                    "createTime": "2026-12-15T15:51:59.528Z",
                    "batchStats": {
                      "requestCount": "7",
                      "successfulRequestCount": "5",
                      "failedRequestCount": "1",
                      "pendingRequestCount": "1"
                    }
                  },
                  "done": false
                }
            """.trimIndent()))
            val client = GeminiBatchClient("test-only", server.url("/"))
            val status = client.status("batches/job")
            assertEquals("BATCH_STATE_RUNNING", status.state)
            assertEquals(7, status.total)
            assertEquals(5, status.succeeded)
            assertEquals(1, status.failed)
            assertEquals(1, status.pending)
            assertEquals(Instant.parse("2026-12-15T15:51:59.528Z").toEpochMilli(), status.createdAtMillis)
            assertNull(status.resultFile)
        }
    }

    @Test fun readsSucceededBatchOutputFileAndState() {
        MockWebServer().use { server ->
            server.enqueue(response("""
                {
                  "name": "batches/job",
                  "metadata": {
                    "state": "BATCH_STATE_SUCCEEDED",
                    "batchStats": { "requestCount": "7", "successfulRequestCount": "7" }
                  },
                  "response": { "responsesFile": "files/batch-output" },
                  "done": true
                }
            """.trimIndent()))
            val client = GeminiBatchClient("test-only", server.url("/"))
            val status = client.status("batches/job")
            assertTrue(isBatchSuccess(status.state))
            assertEquals("files/batch-output", status.resultFile)
            assertEquals(7, status.total)
            assertEquals(7, status.succeeded)
            assertEquals(0, status.failed)
        }
    }

    @Test fun recognizesBatchStateNames() {
        assertTrue(isBatchSuccess("BATCH_STATE_SUCCEEDED"))
        assertTrue(isBatchSuccess("JOB_STATE_SUCCEEDED"))
        assertTrue(isBatchFailure("BATCH_STATE_EXPIRED"))
        assertTrue(isBatchFailure("JOB_STATE_FAILED"))
        assertFalse(isBatchSuccess("BATCH_STATE_RUNNING"))
        assertFalse(isBatchFailure("BATCH_STATE_PENDING"))
    }

    private fun response(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
}
