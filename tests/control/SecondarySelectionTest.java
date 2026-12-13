package io.github.lightjunction.androidmcp.core.control;

import java.util.*;

public final class SecondarySelectionTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        check(SecondarySelection.matches("org.demo.Mail","邮箱","mail"));
        check(SecondarySelection.matches("org.demo.Mail","邮箱","邮箱"));
        check(!SecondarySelection.matches("org.demo.Mail","邮箱","calendar"));
        Set<String> apps=Set.of("a","b","c");
        SecondarySelection current=new SecondarySelection(apps,null);
        check(current.automatic() && current.chosen.equals(apps));
        check(new SecondarySelection(Set.of("a","b","c","d"),current.snapshot()).chosen.size()==4);
        current.change(List.of("a","c"),SecondarySelection.Bulk.INVERT,true);
        check(current.chosen.equals(Set.of("b")) && !current.automatic());
        current.change(List.of("a"),SecondarySelection.Bulk.ALL,true);
        check(current.chosen.equals(Set.of("a","b")));
        current.change(List.of("a"),SecondarySelection.Bulk.NONE,true);
        check(current.chosen.equals(Set.of("b")));
        current.toggle("c");
        check(current.snapshot().equals(Set.of("b","c")));
        var restored=new SecondarySelection(Set.of("c","d"),current.snapshot());
        check(restored.chosen.equals(Set.of("c")));
        current.change(apps,SecondarySelection.Bulk.NONE,false);
        check(new SecondarySelection(apps,current.snapshot()).chosen.isEmpty());
        current.change(apps,SecondarySelection.Bulk.INVERT,false);
        check(current.chosen.equals(apps) && !current.automatic());
        current.change(apps,SecondarySelection.Bulk.ALL,false);
        check(current.automatic() && current.snapshot()==null);
        current.change(List.of(),SecondarySelection.Bulk.NONE,true);
        check(current.automatic());
        try { current.toggle("invalid"); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { check(current.chosen.equals(apps)); }
        System.out.println("SecondarySelectionTest OK");
    }
}
