package il.co.dangot.alerts;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Minimal .xlsx writer (plain Java, no Android APIs) for the monthly expenses report:
 * one sheet per technician, one row per expense, the receipt photo placed in its row.
 * Opens in Excel, LibreOffice and Google Sheets.
 */
public final class XlsxWriter {

    /** One expense row. photo = JPEG bytes or null; photoW/photoH = its pixel size. */
    public static final class Row {
        public final String date, name, vehicle, reason;
        public final double amount;
        public final byte[] photo;
        public final int photoW, photoH;

        public Row(String date, String name, String vehicle, double amount, String reason,
                   byte[] photo, int photoW, int photoH) {
            this.date = date; this.name = name; this.vehicle = vehicle; this.amount = amount;
            this.reason = reason; this.photo = photo; this.photoW = photoW; this.photoH = photoH;
        }
    }

    public static final class Sheet {
        public final String name;
        public final List<Row> rows = new ArrayList<>();
        public Sheet(String name) { this.name = name; }
    }

    private static final String[] HEADERS = {"תאריך", "שם מלא", "מס' רכב", "סכום", "סיבה", "צילום"};
    private static final double[] WIDTHS = {17, 20, 13, 12, 34, 44};
    private static final double PHOTO_BOX_H_PT = 150, PHOTO_BOX_W_PT = 225, ROW_H_PT = 158;
    private static final long EMU_PER_PT = 12700;

    private XlsxWriter() {}

    public static void write(List<Sheet> sheets, OutputStream out) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(out);
        List<String> names = sheetNames(sheets);
        int n = sheets.size();

        StringBuilder ct = new StringBuilder();
        ct.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
          .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
          .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
          .append("<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>")
          .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
          .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 1; i <= n; i++) {
            ct.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
              .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            if (hasPhotos(sheets.get(i - 1)))
                ct.append("<Override PartName=\"/xl/drawings/drawing").append(i)
                  .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>");
        }
        ct.append("</Types>");
        put(zip, "[Content_Types].xml", ct.toString());

        put(zip, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
            + "</Relationships>");

        StringBuilder wb = new StringBuilder();
        wb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
          .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
          .append("<bookViews><workbookView/></bookViews><sheets>");
        for (int i = 1; i <= n; i++)
            wb.append("<sheet name=\"").append(esc(names.get(i - 1))).append("\" sheetId=\"").append(i)
              .append("\" r:id=\"rId").append(i).append("\"/>");
        wb.append("</sheets></workbook>");
        put(zip, "xl/workbook.xml", wb.toString());

        StringBuilder wr = new StringBuilder();
        wr.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= n; i++)
            wr.append("<Relationship Id=\"rId").append(i)
              .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
              .append(i).append(".xml\"/>");
        wr.append("<Relationship Id=\"rId").append(n + 1)
          .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        wr.append("</Relationships>");
        put(zip, "xl/_rels/workbook.xml.rels", wr.toString());

        put(zip, "xl/styles.xml", STYLES);

        int img = 0;
        for (int i = 1; i <= n; i++) {
            Sheet s = sheets.get(i - 1);
            boolean photos = hasPhotos(s);
            put(zip, "xl/worksheets/sheet" + i + ".xml", sheetXml(s, photos));
            if (!photos) continue;
            put(zip, "xl/worksheets/_rels/sheet" + i + ".xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing\" Target=\"../drawings/drawing" + i + ".xml\"/>"
                + "</Relationships>");
            StringBuilder dr = new StringBuilder();
            StringBuilder drr = new StringBuilder();
            dr.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
              .append("<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\" ")
              .append("xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" ")
              .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");
            drr.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
               .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            int local = 0;
            for (int r = 0; r < s.rows.size(); r++) {
                Row row = s.rows.get(r);
                if (row.photo == null || row.photo.length == 0) continue;
                img++; local++;
                String media = "image" + img + ".jpeg";
                put(zip, "xl/media/" + media, row.photo);
                drr.append("<Relationship Id=\"rId").append(local)
                   .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/")
                   .append(media).append("\"/>");
                double w = Math.max(1, row.photoW), h = Math.max(1, row.photoH);
                double scale = Math.min(PHOTO_BOX_W_PT / w, PHOTO_BOX_H_PT / h);
                long cx = Math.round(w * scale * EMU_PER_PT), cy = Math.round(h * scale * EMU_PER_PT);
                dr.append("<xdr:oneCellAnchor><xdr:from><xdr:col>5</xdr:col><xdr:colOff>38100</xdr:colOff>")
                  .append("<xdr:row>").append(r + 1).append("</xdr:row><xdr:rowOff>38100</xdr:rowOff></xdr:from>")
                  .append("<xdr:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                  .append("<xdr:pic><xdr:nvPicPr><xdr:cNvPr id=\"").append(local + 1).append("\" name=\"צילום ").append(local)
                  .append("\"/><xdr:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></xdr:cNvPicPr></xdr:nvPicPr>")
                  .append("<xdr:blipFill><a:blip r:embed=\"rId").append(local).append("\"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill>")
                  .append("<xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy)
                  .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic>")
                  .append("<xdr:clientData/></xdr:oneCellAnchor>");
            }
            dr.append("</xdr:wsDr>");
            drr.append("</Relationships>");
            put(zip, "xl/drawings/drawing" + i + ".xml", dr.toString());
            put(zip, "xl/drawings/_rels/drawing" + i + ".xml.rels", drr.toString());
        }
        zip.finish();
    }

    private static boolean hasPhotos(Sheet s) {
        for (Row r : s.rows) if (r.photo != null && r.photo.length > 0) return true;
        return false;
    }

    private static String sheetXml(Sheet s, boolean photos) {
        StringBuilder x = new StringBuilder();
        x.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
         .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
         .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
         .append("<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>")
         .append("<sheetViews><sheetView rightToLeft=\"1\" workbookViewId=\"0\">")
         .append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>")
         .append("<sheetFormatPr defaultRowHeight=\"15\"/><cols>");
        for (int c = 0; c < WIDTHS.length; c++)
            x.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1)
             .append("\" width=\"").append(WIDTHS[c]).append("\" customWidth=\"1\"/>");
        x.append("</cols><sheetData>");
        x.append("<row r=\"1\" ht=\"22\" customHeight=\"1\">");
        for (int c = 0; c < HEADERS.length; c++) str(x, c, 1, HEADERS[c], 1);
        x.append("</row>");
        int r = 2;
        for (Row row : s.rows) {
            boolean p = row.photo != null && row.photo.length > 0;
            x.append("<row r=\"").append(r).append("\"");
            if (p) x.append(" ht=\"").append(ROW_H_PT).append("\" customHeight=\"1\"");
            x.append(">");
            str(x, 0, r, row.date, 2);
            str(x, 1, r, row.name, 2);
            str(x, 2, r, row.vehicle, 2);
            x.append("<c r=\"D").append(r).append("\" s=\"3\"><v>").append(num(row.amount)).append("</v></c>");
            str(x, 4, r, row.reason, 2);
            if (!p) str(x, 5, r, "אין צילום", 2);
            x.append("</row>");
            r++;
        }
        if (!s.rows.isEmpty()) {
            x.append("<row r=\"").append(r).append("\" ht=\"20\" customHeight=\"1\">");
            str(x, 2, r, "סה\"כ", 4);
            x.append("<c r=\"D").append(r).append("\" s=\"4\"><f>SUM(D2:D").append(r - 1).append(")</f><v>")
             .append(num(total(s))).append("</v></c></row>");
        }
        x.append("</sheetData><pageMargins left=\"0.5\" right=\"0.5\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/>")
         .append("<pageSetup paperSize=\"9\" orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/>");
        if (photos) x.append("<drawing r:id=\"rId1\"/>");
        x.append("</worksheet>");
        return x.toString();
    }

    private static double total(Sheet s) {
        double t = 0;
        for (Row r : s.rows) t += r.amount;
        return t;
    }

    private static String num(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
        return Double.toString(d);
    }

    private static void str(StringBuilder x, int col, int row, String v, int style) {
        x.append("<c r=\"").append((char) ('A' + col)).append(row).append("\" s=\"").append(style)
         .append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(esc(v == null ? "" : v))
         .append("</t></is></c>");
    }

    /** Excel sheet names: max 31 chars, none of []:*?/\ and unique (case-insensitive). */
    static List<String> sheetNames(List<Sheet> sheets) {
        List<String> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Sheet s : sheets) {
            String base = (s.name == null ? "" : s.name).replaceAll("[\\[\\]:*?/\\\\']", " ").trim();
            if (base.isEmpty()) base = "גיליון";
            if (base.length() > 31) base = base.substring(0, 31);
            String name = base;
            int k = 2;
            while (used.contains(name.toLowerCase())) {
                String suf = " " + k++;
                name = (base.length() + suf.length() > 31 ? base.substring(0, 31 - suf.length()) : base) + suf;
            }
            used.add(name.toLowerCase());
            out.add(name);
        }
        return out;
    }

    private static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default:
                    // drop control chars that are illegal in XML 1.0 (keep tab/newline)
                    if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') break;
                    b.append(c);
            }
        }
        return b.toString();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        put(zip, name, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void put(ZipOutputStream zip, String name, byte[] content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private static final String STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
        + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"#,##0.00 &quot;₪&quot;\"/></numFmts>"
        + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Arial\"/></font>"
        + "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Arial\"/></font></fonts>"
        + "<fills count=\"4\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
        + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF0D3B66\"/><bgColor indexed=\"64\"/></patternFill></fill>"
        + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE8EEFB\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>"
        + "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>"
        + "<border><left style=\"thin\"><color rgb=\"FFC9D1DC\"/></left><right style=\"thin\"><color rgb=\"FFC9D1DC\"/></right>"
        + "<top style=\"thin\"><color rgb=\"FFC9D1DC\"/></top><bottom style=\"thin\"><color rgb=\"FFC9D1DC\"/></bottom><diagonal/></border></borders>"
        + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
        + "<cellXfs count=\"5\">"
        + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
        + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
        + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf>"
        + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\"/></xf>"
        + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFill=\"1\" applyBorder=\"1\"><alignment vertical=\"center\"/></xf>"
        + "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
        + "</styleSheet>";
}
