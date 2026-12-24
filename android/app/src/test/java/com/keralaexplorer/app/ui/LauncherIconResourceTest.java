package com.keralaexplorer.app.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Launcher icon resources ("Canopy on the Current", docs/brand/README.md).
 *
 * <p>Parses the source XML (not the compiled APK) and checks the manifest icon, the adaptive
 * icon layers, the absence of roundIcon and launcher bitmaps, and that the foreground vector
 * reproduces the approved v3 geometry and the SVG master in docs/brand/ exactly.
 */
public class LauncherIconResourceTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    /** Approved v3 geometry (owner-approved concept; must match docs/brand/kerala-explorer-mark.svg). */
    private static final String APPROVED_CANOPY =
            "M28,52 C29.5,45 36,39.5 46,38 C59,36.5 69,39 71.5,45.5 L72.5,52 Q50,49.5 28,52 Z";
    private static final String APPROVED_WAVE =
            "M27.5,65.5 C33.5,61 39.5,61 45.5,64 C51.5,67 59,68.5 67,65.5 C74,63 79,57.5 83,51";
    private static final double WAVE_STROKE_WIDTH = 7.0;

    private static final Pattern PATH_TOKEN =
            Pattern.compile("[A-Za-z]|-?\\d*\\.?\\d+(?:[eE][-+]?\\d+)?");

    private static File moduleDir;
    private static File resDir;
    private static Map<String, String> colours;

    @BeforeClass
    public static void locateModule() throws Exception {
        // Gradle runs unit tests with the module directory as the working directory; fall back
        // to the repository root layout when run from elsewhere.
        File cwd = new File(System.getProperty("user.dir")).getAbsoluteFile();
        File[] candidates = {cwd, new File(cwd, "app"), new File(cwd, "android/app")};
        for (File c : candidates) {
            if (new File(c, "src/main/AndroidManifest.xml").isFile()) {
                moduleDir = c;
                break;
            }
        }
        assertNotNull("app module directory not found from " + cwd, moduleDir);
        resDir = new File(moduleDir, "src/main/res");
        colours = readColours();
    }

    @Test
    public void manifest_declaresAdaptiveLauncherIcon_withoutRoundIcon() throws Exception {
        Element app = firstElement(parse(new File(moduleDir, "src/main/AndroidManifest.xml")), "application");
        assertEquals("@mipmap/ic_launcher", app.getAttributeNS(ANDROID_NS, "icon"));
        assertFalse("roundIcon must not be declared", app.hasAttributeNS(ANDROID_NS, "roundIcon"));
        assertEquals("@string/app_name", app.getAttributeNS(ANDROID_NS, "label"));
    }

    @Test
    public void adaptiveIcon_hasBlackBackground_orangeForeground_andMonochromeReusingForeground()
            throws Exception {
        Document doc = parse(new File(resDir, "mipmap-anydpi/ic_launcher.xml"));
        Element root = doc.getDocumentElement();
        assertEquals("adaptive-icon", root.getTagName());

        String background = firstElement(doc, "background").getAttributeNS(ANDROID_NS, "drawable");
        assertEquals("@color/ke_black", background);
        assertEquals("#000000", resolveColour(background));

        assertEquals("@drawable/ic_launcher_foreground",
                firstElement(doc, "foreground").getAttributeNS(ANDROID_NS, "drawable"));
        assertEquals("@drawable/ic_launcher_foreground",
                firstElement(doc, "monochrome").getAttributeNS(ANDROID_NS, "drawable"));
    }

    @Test
    public void noLauncherBitmapsOrRedundantIconVariants() {
        File[] dirs = resDir.listFiles();
        assertNotNull(dirs);
        List<String> found = new ArrayList<>();
        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                boolean bitmap = n.endsWith(".png") || n.endsWith(".webp");
                if ((dir.getName().startsWith("mipmap") && bitmap)
                        || n.startsWith("ic_launcher_round")) {
                    found.add(dir.getName() + "/" + f.getName());
                }
            }
        }
        assertTrue("unexpected launcher bitmaps / round icons: " + found, found.isEmpty());

        File[] mipmapDirs = resDir.listFiles((d, n) -> n.startsWith("mipmap"));
        assertNotNull(mipmapDirs);
        assertEquals("only mipmap-anydpi is expected", 1, mipmapDirs.length);
        assertEquals("mipmap-anydpi", mipmapDirs[0].getName());
    }

    @Test
    public void foregroundVector_matchesApprovedGeometry() throws Exception {
        Document doc = parse(new File(resDir, "drawable/ic_launcher_foreground.xml"));
        Element vector = doc.getDocumentElement();
        assertEquals("vector", vector.getTagName());
        assertEquals("108dp", vector.getAttributeNS(ANDROID_NS, "width"));
        assertEquals("108dp", vector.getAttributeNS(ANDROID_NS, "height"));
        assertEquals("108", vector.getAttributeNS(ANDROID_NS, "viewportWidth"));
        assertEquals("108", vector.getAttributeNS(ANDROID_NS, "viewportHeight"));

        NodeList paths = doc.getElementsByTagName("path");
        assertEquals(2, paths.getLength());
        Element canopy = (Element) paths.item(0);
        Element wave = (Element) paths.item(1);

        assertEquals(normalise(APPROVED_CANOPY), normalise(canopy.getAttributeNS(ANDROID_NS, "pathData")));
        assertEquals("#FF8C00", resolveColour(canopy.getAttributeNS(ANDROID_NS, "fillColor")));
        assertFalse("canopy is a fill only", canopy.hasAttributeNS(ANDROID_NS, "strokeColor"));

        assertEquals(normalise(APPROVED_WAVE), normalise(wave.getAttributeNS(ANDROID_NS, "pathData")));
        assertEquals("#FF8C00", resolveColour(wave.getAttributeNS(ANDROID_NS, "strokeColor")));
        assertEquals(WAVE_STROKE_WIDTH,
                Double.parseDouble(wave.getAttributeNS(ANDROID_NS, "strokeWidth")), 0.0);
        assertEquals("round", wave.getAttributeNS(ANDROID_NS, "strokeLineCap"));
        assertEquals("round", wave.getAttributeNS(ANDROID_NS, "strokeLineJoin"));
        assertEquals("wave must not be filled", "#00000000",
                wave.getAttributeNS(ANDROID_NS, "fillColor").toUpperCase(Locale.ROOT));
    }

    @Test
    public void foregroundVector_matchesSvgMaster() throws Exception {
        File svg = new File(moduleDir, "../../docs/brand/kerala-explorer-mark.svg");
        assertTrue("SVG master missing: " + svg, svg.isFile());
        Document master = parse(svg);
        Map<String, Element> byId = new HashMap<>();
        NodeList svgPaths = master.getElementsByTagNameNS("*", "path");
        for (int i = 0; i < svgPaths.getLength(); i++) {
            Element p = (Element) svgPaths.item(i);
            byId.put(p.getAttribute("id"), p);
        }
        Element svgCanopy = byId.get("canopy");
        Element svgWave = byId.get("current");
        assertNotNull(svgCanopy);
        assertNotNull(svgWave);

        Document vector = parse(new File(resDir, "drawable/ic_launcher_foreground.xml"));
        NodeList paths = vector.getElementsByTagName("path");
        Element canopy = (Element) paths.item(0);
        Element wave = (Element) paths.item(1);

        assertEquals(normalise(svgCanopy.getAttribute("d")),
                normalise(canopy.getAttributeNS(ANDROID_NS, "pathData")));
        assertEquals(normalise(svgWave.getAttribute("d")),
                normalise(wave.getAttributeNS(ANDROID_NS, "pathData")));
        assertEquals(Double.parseDouble(svgWave.getAttribute("stroke-width")),
                Double.parseDouble(wave.getAttributeNS(ANDROID_NS, "strokeWidth")), 0.0);
        assertEquals(svgWave.getAttribute("stroke-linecap"), wave.getAttributeNS(ANDROID_NS, "strokeLineCap"));
        assertEquals(svgWave.getAttribute("stroke-linejoin"), wave.getAttributeNS(ANDROID_NS, "strokeLineJoin"));
        assertEquals(svgCanopy.getAttribute("fill").toUpperCase(Locale.ROOT),
                resolveColour(canopy.getAttributeNS(ANDROID_NS, "fillColor")));
        assertEquals("none", svgWave.getAttribute("fill"));
    }

    @Test
    public void approvedGeometry_staysInsideSafeZone_withTransparentGap() {
        List<double[]> canopy = sample(APPROVED_CANOPY);
        List<double[]> wave = sample(APPROVED_WAVE);
        double half = WAVE_STROKE_WIDTH / 2;
        double farCanopy = 0, farWave = 0, gap = Double.MAX_VALUE;
        for (double[] p : canopy) farCanopy = Math.max(farCanopy, Math.hypot(p[0] - 54, p[1] - 54));
        for (double[] p : wave) farWave = Math.max(farWave, Math.hypot(p[0] - 54, p[1] - 54) + half);
        for (double[] p : canopy) {
            for (double[] q : wave) gap = Math.min(gap, Math.hypot(p[0] - q[0], p[1] - q[1]) - half);
        }
        assertTrue("canopy outside 66 dp safe zone: " + farCanopy, farCanopy <= 33.0);
        assertTrue("wave outside 66 dp safe zone: " + farWave, farWave <= 33.0);
        assertTrue("canopy-wave gap below 4 dp: " + gap, gap >= 4.0);
    }

    // --- helpers -------------------------------------------------------------------------

    private static Document parse(File f) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(f);
    }

    private static Element firstElement(Document doc, String tag) {
        NodeList list = doc.getElementsByTagName(tag);
        assertTrue("missing <" + tag + ">", list.getLength() > 0);
        return (Element) list.item(0);
    }

    private static Map<String, String> readColours() throws Exception {
        Map<String, String> out = new HashMap<>();
        File[] files = new File(resDir, "values").listFiles((d, n) -> n.endsWith(".xml"));
        assertNotNull(files);
        for (File f : files) {
            NodeList list = parse(f).getElementsByTagName("color");
            for (int i = 0; i < list.getLength(); i++) {
                Node n = list.item(i);
                out.put(((Element) n).getAttribute("name"), n.getTextContent().trim());
            }
        }
        return out;
    }

    private static String resolveColour(String value) {
        String v = value;
        for (int i = 0; i < 10 && v != null && v.startsWith("@color/"); i++) {
            v = colours.get(v.substring("@color/".length()));
        }
        assertNotNull("unresolved colour " + value, v);
        return v.toUpperCase(Locale.ROOT);
    }

    /** Canonical numeric form of absolute path data (7 == 7.0). */
    private static String normalise(String d) {
        assertNotNull(d);
        StringBuilder sb = new StringBuilder();
        Matcher m = PATH_TOKEN.matcher(d);
        while (m.find()) {
            String t = m.group();
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.isLetter(t.charAt(0)) ? t : Double.toString(Double.parseDouble(t)));
        }
        return sb.toString();
    }

    /** Samples absolute M/L/C/Q/Z path data (the only commands the master uses). */
    private static List<double[]> sample(String d) {
        List<String> tokens = new ArrayList<>();
        Matcher m = PATH_TOKEN.matcher(d);
        while (m.find()) tokens.add(m.group());
        List<double[]> pts = new ArrayList<>();
        double[] cur = null, start = null;
        char cmd = 0;
        int i = 0;
        final int n = 200;
        while (i < tokens.size()) {
            String t = tokens.get(i);
            if (Character.isLetter(t.charAt(0))) {
                cmd = t.charAt(0);
                assertTrue("unsupported path command " + cmd, "MLCQZ".indexOf(cmd) >= 0);
                i++;
                if (cmd == 'Z') {
                    line(pts, cur, start, n);
                    cur = start;
                }
                continue;
            }
            int count = cmd == 'C' ? 6 : cmd == 'Q' ? 4 : 2;
            double[] v = new double[count];
            for (int k = 0; k < count; k++) v[k] = Double.parseDouble(tokens.get(i + k));
            i += count;
            if (cmd == 'M') {
                cur = start = new double[]{v[0], v[1]};
                cmd = 'L';
            } else if (cmd == 'L') {
                double[] end = {v[0], v[1]};
                line(pts, cur, end, n);
                cur = end;
            } else if (cmd == 'Q') {
                for (int s = 0; s <= n; s++) {
                    double u = (double) s / n, a = (1 - u) * (1 - u), b = 2 * (1 - u) * u, c = u * u;
                    pts.add(new double[]{a * cur[0] + b * v[0] + c * v[2], a * cur[1] + b * v[1] + c * v[3]});
                }
                cur = new double[]{v[2], v[3]};
            } else {
                for (int s = 0; s <= n; s++) {
                    double u = (double) s / n;
                    double a = Math.pow(1 - u, 3), b = 3 * Math.pow(1 - u, 2) * u, c = 3 * (1 - u) * u * u, e = u * u * u;
                    pts.add(new double[]{a * cur[0] + b * v[0] + c * v[2] + e * v[4],
                            a * cur[1] + b * v[1] + c * v[3] + e * v[5]});
                }
                cur = new double[]{v[4], v[5]};
            }
        }
        assertNull("path did not parse fully", i < tokens.size() ? tokens.get(i) : null);
        return pts;
    }

    private static void line(List<double[]> pts, double[] a, double[] b, int n) {
        for (int s = 0; s <= n; s++) {
            double u = (double) s / n;
            pts.add(new double[]{a[0] + (b[0] - a[0]) * u, a[1] + (b[1] - a[1]) * u});
        }
    }
}
