package com.example.ecommerce.service.storage;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class R2StorageTest {

    /** AWS's published Signature V4 example for S3 ("GET Object" with a Range header). */
    @Test
    void signatureMatchesTheAwsReferenceExample() {
        String auth = R2Storage.sign("GET", "examplebucket.s3.amazonaws.com", "/test.txt", Map.of("range", "bytes=0-9"),
                new byte[0], "20130524T000000Z", "us-east-1",
                "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY");
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request, "
                + "SignedHeaders=host;range;x-amz-content-sha256;x-amz-date, "
                + "Signature=f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41", auth);
    }

    /** AWS's published Signature V4 example for a bucket listing ("GET Bucket" with max-keys and prefix). */
    @Test
    void signatureWithQueryMatchesTheAwsReferenceExample() {
        String query = R2Storage.canonicalQuery(Map.of("max-keys", "2", "prefix", "J"));
        assertEquals("max-keys=2&prefix=J", query);
        String auth = R2Storage.sign("GET", "examplebucket.s3.amazonaws.com", "/", query, Map.of(),
                new byte[0], "20130524T000000Z", "us-east-1",
                "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY");
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request, "
                + "SignedHeaders=host;x-amz-content-sha256;x-amz-date, "
                + "Signature=34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7", auth);
    }

    @Test
    void queryValuesAreFullyEncoded() {
        assertEquals("continuation-token=a%2Fb%2Bc%3D&list-type=2&prefix=media%2F",
                R2Storage.canonicalQuery(Map.of("prefix", "media/", "list-type", "2", "continuation-token", "a/b+c=")));
    }

    @Test
    void listingKeysAndSizesAreRead() {
        String xml = "<ListBucketResult><IsTruncated>false</IsTruncated>"
                + "<Contents><Key>media/0bf38ca9aa</Key><Size>2988046</Size></Contents>"
                + "<Contents><Key>media/0bf38ca9aa-w640</Key><Size>41000</Size></Contents></ListBucketResult>";
        var items = R2Storage.parseListing(xml);
        assertEquals(2, items.size());
        assertEquals(new R2Storage.Item("media/0bf38ca9aa", 2988046), items.get(0));
        assertEquals("media/0bf38ca9aa-w640", items.get(1).key());
    }

    @Test
    void pathSegmentsAreEncodedButSlashesKept() {
        assertEquals("/bucket/media/a%20b%2B%C3%A9.jpg", R2Storage.encodePath("/bucket/media/a b+é.jpg"));
        assertEquals("/bucket/media/2026/x-y_z.~1.mp4", R2Storage.encodePath("/bucket/media/2026/x-y_z.~1.mp4"));
    }

    @Test
    void offUntilEverySettingIsPresent() {
        assertFalse(new R2Storage("", "", "", "", "").enabled());
        assertFalse(new R2Storage("acc", "key", "secret", "bucket", "http://insecure").enabled());
        R2Storage on = new R2Storage("acc", "key", "secret", "bucket", "https://pub-x.r2.dev/");
        assertTrue(on.enabled());
        assertEquals("https://pub-x.r2.dev/media/a.jpg", on.publicUrl("media/a.jpg"));
        assertNotNull("x".getBytes(StandardCharsets.UTF_8));
    }
}
