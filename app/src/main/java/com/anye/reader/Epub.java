package com.anye.reader;

import java.io.*;
import java.net.URI;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.DocumentBuilder;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.w3c.dom.*;

final class Epub implements Closeable {
    final ZipFile archive;
    String coverPath;
    final List<TocEntry> contents = new ArrayList<>();

    static final class TocEntry {
        final String title;
        final int chapter;
        final String fragment;

        TocEntry(String title, int chapter, String fragment) {
            this.title = title;
            this.chapter = chapter;
            this.fragment = fragment;
        }
    }
    final List<String> chapters = new ArrayList<>();

    Epub(File file) throws Exception {
        archive = new ZipFile(file);
        try {
            Element container = xml("META-INF/container.xml");
            NodeList roots = container.getElementsByTagNameNS("*", "rootfile");
            if (roots.getLength() == 0) throw new IOException("缺少 EPUB 目录");
            String packagePath = ((Element) roots.item(0)).getAttribute("full-path");
            Element book = xml(packagePath);
            Map<String, String> paths = new HashMap<>();
            String navigation = null;
            String ncx = null;
            String legacyCover = "";
            NodeList metadata = book.getElementsByTagNameNS("*", "meta");
            for (int i = 0; i < metadata.getLength(); i++) {
                Element meta = (Element) metadata.item(i);
                if ("cover".equals(meta.getAttribute("name"))) legacyCover = meta.getAttribute("content");
            }
            NodeList items = book.getElementsByTagNameNS("*", "item");
            URI base = new URI("https", "book.invalid", "/" + packagePath, null);
            for (int i = 0; i < items.getLength(); i++) {
                Element item = (Element) items.item(i);
                URI path = base.resolve(item.getAttribute("href")).normalize();
                if ("book.invalid".equals(path.getHost()) && path.getPath() != null) {
                    String entry = path.getPath().substring(1);
                    paths.put(item.getAttribute("id"), entry);
                    List<String> properties = Arrays.asList(item.getAttribute("properties").split("\\s+"));
                    if (properties.contains("nav")) navigation = entry;
                    if ("application/x-dtbncx+xml".equals(item.getAttribute("media-type"))) ncx = entry;
                    if (item.getAttribute("media-type").startsWith("image/")
                            && (properties.contains("cover-image")
                            || (!legacyCover.isEmpty() && legacyCover.equals(item.getAttribute("id"))))) {
                        coverPath = entry;
                    }
                }
            }
            NodeList order = book.getElementsByTagNameNS("*", "itemref");
            for (int i = 0; i < order.getLength(); i++) {
                String path = paths.get(((Element) order.item(i)).getAttribute("idref"));
                if (path != null && archive.getEntry(path) != null) chapters.add(path);
            }
            if (chapters.isEmpty()) throw new IOException("找不到可阅读章节");
            if (navigation != null) readNavigation(navigation, false);
            if (contents.isEmpty() && ncx != null) readNavigation(ncx, true);
            if (contents.isEmpty()) {
                for (int i = 0; i < chapters.size(); i++) {
                    contents.add(new TocEntry("第 " + (i + 1) + " 章", i, null));
                }
            }
        } catch (Exception error) {
            archive.close();
            throw error;
        }
    }

    private void readNavigation(String path, boolean ncx) {
        try {
            Element navigation = xml(path);
            URI base = new URI("https", "book.invalid", "/" + path, null);
            if (ncx) {
                NodeList points = navigation.getElementsByTagNameNS("*", "navPoint");
                for (int i = 0; i < points.getLength(); i++) {
                    Element point = (Element) points.item(i);
                    NodeList labels = point.getElementsByTagNameNS("*", "navLabel");
                    NodeList targets = point.getElementsByTagNameNS("*", "content");
                    if (labels.getLength() > 0 && targets.getLength() > 0) {
                        addEntry(base, ((Element) targets.item(0)).getAttribute("src"),
                                labels.item(0).getTextContent());
                    }
                }
            } else {
                NodeList sections = navigation.getElementsByTagNameNS("*", "nav");
                for (int i = 0; i < sections.getLength(); i++) {
                    Element section = (Element) sections.item(i);
                    String type = section.getAttributeNS("http://www.idpf.org/2007/ops", "type");
                    if (!Arrays.asList(type.split("\\s+")).contains("toc")
                            && !"doc-toc".equals(section.getAttribute("role"))) continue;
                    NodeList links = section.getElementsByTagNameNS("*", "a");
                    for (int j = 0; j < links.getLength(); j++) {
                        Element link = (Element) links.item(j);
                        addEntry(base, link.getAttribute("href"), link.getTextContent());
                    }
                    break;
                }
            }
        } catch (Exception ignored) {
            // Reading order remains usable when a book has malformed navigation.
        }
    }

    private void addEntry(URI base, String href, String label) {
        try {
            URI target = base.resolve(href).normalize();
            String path = target.getPath();
            if (!"book.invalid".equals(target.getHost()) || path == null || path.length() < 2) return;
            int chapter = chapters.indexOf(path.substring(1));
            String title = label.trim().replaceAll("\\s+", " ");
            if (chapter >= 0 && !title.isEmpty()) contents.add(new TocEntry(title, chapter, target.getFragment()));
        } catch (IllegalArgumentException ignored) {
            // Skip broken destinations and retain the rest of the contents.
        }
    }

    private Element xml(String path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) -> {
            throw new SAXException("EPUB 不允许引用外部 XML 实体");
        });
        try (InputStream input = open(path)) {
            if (input == null) throw new FileNotFoundException(path);
            return builder.parse(new InputSource(input)).getDocumentElement();
        }
    }

    synchronized InputStream open(String path) throws IOException {
        ZipEntry entry = archive.getEntry(path);
        if (entry == null || entry.isDirectory() || entry.getSize() > 24_000_000) return null;
        return archive.getInputStream(entry);
    }

    @Override public synchronized void close() throws IOException {
        archive.close();
    }
}
