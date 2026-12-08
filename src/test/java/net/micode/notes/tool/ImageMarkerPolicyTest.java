/*
 * 本次维护新增：ImageMarkerPolicy 的纯 JVM 单元测试。
 */

package net.micode.notes.tool;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ImageMarkerPolicyTest {

    @Test
    public void collectsReferencedNamesFromMultipleNotes() {
        List<String> contents = Arrays.asList(
                "周末去爬山 [img:img_aaa.jpg] 风景不错",
                "第二个便签 [img:img_bbb.png]",
                null,
                "");
        Set<String> names = ImageMarkerPolicy.collectReferencedNames(contents);

        assertEquals(2, names.size());
        assertTrue(names.contains("img_aaa.jpg"));
        assertTrue(names.contains("img_bbb.png"));
    }

    @Test
    public void deduplicatesSameImageReferencedTwice() {
        List<String> contents = Arrays.asList(
                "[img:img_same.jpg]",
                "同一张图再次出现 [img:img_same.jpg]");
        assertEquals(1, ImageMarkerPolicy.collectReferencedNames(contents).size());
    }

    @Test
    public void ignoresMalformedMarkers() {
        List<String> contents = Arrays.asList(
                "[img:没有扩展名]",
                "[img:img_x.gif]",
                "[image:img_y.jpg]",
                "普通文本 [img:img_ok.jpg]");
        Set<String> names = ImageMarkerPolicy.collectReferencedNames(contents);

        assertEquals(1, names.size());
        assertTrue(names.contains("img_ok.jpg"));
    }

    @Test
    public void findsOrphansOnlyWhenNotReferenced() {
        List<String> stored = Arrays.asList("img_a.jpg", "img_b.jpg", "img_c.png");
        Set<String> referenced = ImageMarkerPolicy.collectReferencedNames(
                Collections.singletonList("[img:img_b.jpg]"));

        List<String> orphans = ImageMarkerPolicy.findOrphans(stored, referenced);

        assertEquals(2, orphans.size());
        assertTrue(orphans.contains("img_a.jpg"));
        assertTrue(orphans.contains("img_c.png"));
        assertFalse(orphans.contains("img_b.jpg"));
    }

    @Test
    public void noOrphanWhenEverythingIsReferenced() {
        List<String> stored = Arrays.asList("img_a.jpg");
        Set<String> referenced = ImageMarkerPolicy.collectReferencedNames(
                Arrays.asList("[img:img_a.jpg]"));
        assertTrue(ImageMarkerPolicy.findOrphans(stored, referenced).isEmpty());
    }

    @Test
    public void formatsSizesWithReasonableUnits() {
        assertEquals("0 B", ImageMarkerPolicy.formatSize(0));
        assertEquals("0 B", ImageMarkerPolicy.formatSize(-5));
        assertEquals("968 B", ImageMarkerPolicy.formatSize(968));
        assertEquals("1.0 KB", ImageMarkerPolicy.formatSize(1024));
        assertEquals("1.5 KB", ImageMarkerPolicy.formatSize(1536));
        assertEquals("2.0 MB", ImageMarkerPolicy.formatSize(1024L * 1024 * 2));
        assertEquals("1.0 GB", ImageMarkerPolicy.formatSize(1024L * 1024 * 1024));
    }

    @Test
    public void recognisesImageFileExtensions() {
        assertTrue(ImageMarkerPolicy.isImageFile("img_a.jpg"));
        assertTrue(ImageMarkerPolicy.isImageFile("img_a.PNG"));
        assertFalse(ImageMarkerPolicy.isImageFile("note.txt"));
        assertFalse(ImageMarkerPolicy.isImageFile(null));
    }

    @Test
    public void handlesNullInputsSafely() {
        assertTrue(ImageMarkerPolicy.collectReferencedNames(null).isEmpty());
        assertTrue(ImageMarkerPolicy.findOrphans(null, null).isEmpty());
        // 没有正文引用时，磁盘上的图片全部视为孤儿
        assertEquals(1, ImageMarkerPolicy.findOrphans(
                Collections.singletonList("img_a.jpg"), null).size());
    }
}