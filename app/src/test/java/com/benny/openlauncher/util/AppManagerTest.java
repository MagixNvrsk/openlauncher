package com.benny.openlauncher.util;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.assertEquals;

public class AppManagerTest {
    @Test
    public void initialScanDoesNotReportRemovals() {
        assertEquals(Collections.emptyList(),
                AppManager.findRemovedItems(Collections.<String>emptyList(), Arrays.asList("a", "b")));
    }

    @Test
    public void reportsSingleRemovedItem() {
        assertEquals(Arrays.asList("b"),
                AppManager.findRemovedItems(Arrays.asList("a", "b"), Arrays.asList("a")));
    }

    @Test
    public void reportsEveryRemovedItem() {
        assertEquals(Arrays.asList("b", "d"),
                AppManager.findRemovedItems(Arrays.asList("a", "b", "c", "d"), Arrays.asList("a", "c")));
    }

    @Test
    public void reportsNoRemovalWhenListsMatch() {
        assertEquals(Collections.emptyList(),
                AppManager.findRemovedItems(Arrays.asList("a", "b"), Arrays.asList("a", "b")));
    }

    @Test
    public void nullNewListMeansAllOldItemsWereRemoved() {
        assertEquals(Arrays.asList("a", "b"),
                AppManager.findRemovedItems(Arrays.asList("a", "b"), null));
    }
}