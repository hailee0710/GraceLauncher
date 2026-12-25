package com.galaxyrio.gracelauncher

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.galaxyrio.gracelauncher.platform.RedditMediaKind
import com.galaxyrio.gracelauncher.platform.gqlPostData
import com.galaxyrio.gracelauncher.platform.parseRedditListing
import com.galaxyrio.gracelauncher.platform.parseRedditPostDetail
import com.galaxyrio.gracelauncher.platform.toRedditPost
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RedditParserTest {
    private val listing = JSONObject(
        """
        {"kind":"Listing","data":{"after":"t3_next","children":[
          {"kind":"t3","data":{
            "id":"abc","title":"A photo","subreddit_name_prefixed":"r/pics",
            "author":"someone","score":1234,"num_comments":56,"created_utc":1700000000.5,
            "permalink":"/r/pics/comments/abc/a_photo/","domain":"i.redd.it",
            "selftext":"","link_flair_text":"OC","over_18":false,"spoiler":false,
            "preview":{"images":[{"source":{"url":"https://i.redd.it/x.jpg?width=640&amp;height=480","width":640,"height":480}}]}
          }},
          {"kind":"t3","data":{
            "id":"def","title":"Text post","subreddit_name_prefixed":"r/AskReddit",
            "author":"other","score":42,"num_comments":7,"created_utc":1700001000,
            "permalink":"/r/AskReddit/comments/def/text_post/","domain":"self.AskReddit",
            "selftext":"  body text  ","link_flair_text":"","thumbnail":"self",
            "stickied":false
          }},
          {"kind":"t3","data":{"id":"promo","title":"Buy things","promoted":true}},
          {"kind":"t3","data":{"id":"sticky","title":"Rules","stickied":true}},
          {"kind":"more","data":{"id":"more1"}}
        ]}}
        """.trimIndent(),
    )

    @Test fun parsesPostsAndCursorSkippingPromotedStickiedAndMore() {
        val result = parseRedditListing(listing)
        assertEquals("t3_next", result.after)
        assertEquals(listOf("abc", "def"), result.posts.map { it.id })

        val photo = result.posts[0]
        assertEquals("A photo", photo.title)
        assertEquals("r/pics", photo.subredditPrefixed)
        assertEquals("someone", photo.author)
        assertEquals(1234, photo.score)
        assertEquals(56, photo.numComments)
        assertEquals(1700000000L, photo.createdUtcSeconds)
        assertEquals("/r/pics/comments/abc/a_photo/", photo.permalink)
        assertEquals("OC", photo.linkFlairText)
        assertEquals("https://i.redd.it/x.jpg?width=640&height=480", photo.imageUrl)
        assertEquals(640, photo.imageWidth)
        assertEquals(480, photo.imageHeight)
        assertEquals(RedditMediaKind.Image, photo.mediaKind)
        assertNull(photo.videoUrl)

        val text = result.posts[1]
        assertEquals("body text", text.selftext)
        assertNull(text.linkFlairText)
        assertNull("Sentinel thumbnails are not images", text.imageUrl)
    }

    @Test fun parsesPostDetailWithNestedCommentsAndVideo() {
        val detail = parseRedditPostDetail(
            JSONArray(
                """
                [{"kind":"Listing","data":{"children":[{"kind":"t3","data":{
                  "id":"vid","title":"Clip","subreddit_name_prefixed":"r/videos",
                  "author":"poster","score":10,"num_comments":3,"created_utc":1700000000,
                  "permalink":"/r/videos/comments/vid/clip/","domain":"v.redd.it",
                  "selftext":"watch this","url":"https://v.redd.it/xyz",
                  "secure_media":{"reddit_video":{"fallback_url":"https://v.redd.it/xyz/DASH_720.mp4","is_gif":false}},
                  "preview":{"images":[{"source":{"url":"https://preview.redd.it/p.jpg","width":320,"height":180}}]}
                }}]}},
                {"kind":"Listing","data":{"children":[
                  {"kind":"t1","data":{"id":"c1","author":"poster","body":"op reply","score":5,
                    "created_utc":1700000060,"depth":0,"replies":{"kind":"Listing","data":{"children":[
                      {"kind":"t1","data":{"id":"c2","author":"[deleted]","body":"gone","score":1,
                        "created_utc":1700000120,"depth":1,"replies":""}}
                    ]}}}},
                  {"kind":"more","data":{"id":"m1","count":7,"children":[]}}
                ]}}]
                """.trimIndent(),
            ),
        ) ?: error("detail missing")
        assertEquals("vid", detail.post.id)
        assertEquals(RedditMediaKind.Video, detail.post.mediaKind)
        assertEquals("https://v.redd.it/xyz/DASH_720.mp4", detail.post.videoUrl)
        assertEquals("https://v.redd.it/xyz", detail.post.url)

        assertEquals(listOf("c1", "c2", "m1"), detail.comments.map { it.id })
        assertEquals(0, detail.comments[0].depth)
        assertEquals(1, detail.comments[1].depth)
        assertEquals("[deleted]", detail.comments[1].author)
        assertTrue(detail.comments[2].isMore)
        assertEquals(7, detail.comments[2].moreCount)
    }

    @Test fun jsonNullFieldsAreNotShownAsNullText() {
        val result = parseRedditListing(
            JSONObject(
                """
                {"data":{"after":null,"children":[{"kind":"t3","data":{
                  "id":"n1","title":"No flair","subreddit_name_prefixed":"r/test",
                  "author":null,"score":1,"num_comments":0,"created_utc":1700000000,
                  "permalink":"/r/test/comments/n1/no_flair/","domain":"self.test",
                  "selftext":null,"link_flair_text":null,"thumbnail":null,"url":null
                }}]}}
                """.trimIndent(),
            ),
        )
        val post = result.posts.single()
        assertNull(post.linkFlairText)
        assertEquals("", post.selftext)
        assertEquals("[deleted]", post.author)
        assertNull(post.imageUrl)
        assertEquals(RedditMediaKind.None, post.mediaKind)
    }

    @Test fun gqlNodeMapsAuthorTitleScoreAndBody() {
        val node = JSONObject(
            """
            {"__typename":"SubredditPost","id":"t3_xyz","postTitle":"Hello GraphQL",
             "authorInfo":{"name":"someone","id":"t2_abc"},
             "subreddit":{"name":"esp32","prefixedName":"r/esp32"},
             "score":42,"commentCount":7,"createdAt":"2026-10-04T00:26:11.575000+0000",
             "permalink":"/r/esp32/comments/xyz/hello/","url":"https://www.reddit.com/r/esp32/comments/xyz/hello/",
             "isSelfPost":true,"content":{"markdown":"body text"},
             "flair":{"text":"Question"},"isNsfw":false,"isSpoiler":false,"isStickied":false}
            """.trimIndent(),
        )
        val post = node.gqlPostData().toRedditPost()
        assertEquals("xyz", post.id)
        assertEquals("Hello GraphQL", post.title)
        assertEquals("someone", post.author)
        assertEquals("r/esp32", post.subredditPrefixed)
        assertEquals(42, post.score)
        assertEquals(7, post.numComments)
        assertEquals("body text", post.selftext)
        assertEquals("Question", post.linkFlairText)
        assertEquals("self.esp32", post.domain)
        assertTrue(post.createdUtcSeconds > 0)
    }

    @Test fun emptyListingHasNoPosts() {
        val result = parseRedditListing(JSONObject("""{"data":{"after":null,"children":[]}}"""))
        assertTrue(result.posts.isEmpty())
        assertNull(result.after)
    }
}
