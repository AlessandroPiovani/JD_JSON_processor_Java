package src;

import ec.tstoolkit.timeseries.simplets.TsData;
import ec.tstoolkit.timeseries.simplets.TsFrequency;
import ec.tstoolkit.timeseries.simplets.TsPeriod;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Legge i dati grezzi da un CSV: prima riga con i nomi delle serie, prima colonna con le date,
 * "NA" o cella vuota per i dati mancanti. Riconosce tutto in automatico.
 *
 * Formati delle date (lo stesso in tutto il file):
 *  - formato ISTAT "AAAAqNN":
 *      mensile NN = mese (1..12); trimestrale NN = trimestre (1..4)
 *      oppure NN = mese di inizio del trimestre (01, 04, 07, 10);
 *  - "gg/mm/aaaa" (es. 01/04/2000), anche con "-" o "." al posto di "/";
 *  - "aaaa-mm-gg" (es. 2000-04-01).
 *  Con le date di calendario il giorno non conta; la frequenza viene dalla distanza tra le date
 *  (1 mese = mensile, 3 mesi = trimestrale) e il trimestre dal mese (gen-mar = I, apr-giu = II, ...),
 *  quindi vanno bene sia il primo mese del trimestre (01/04/2000) sia l'ultimo (30/06/2000).
 *
 * Separatore: ";" (con la virgola come separatore decimale) oppure "," o tabulazione, riconosciuto
 * dalla prima riga. Le virgolette vengono tolte.
 *
 * Ogni serie va dal primo all'ultimo valore non mancante; i valori mancanti in mezzo restano
 * mancanti (NaN, stimati da TRAMO). Le date devono essere consecutive.
 */
public class DataReaderCSV_IstatFormat {

    private static final Pattern ISTAT = Pattern.compile("^([0-9]{4})q([0-9]{1,2})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DMY   = Pattern.compile("^([0-9]{1,2})[/.-]([0-9]{1,2})[/.-]([0-9]{4})$");
    private static final Pattern YMD   = Pattern.compile("^([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})$");

    public static Map<String, TsData> readData(String filePath) throws IOException, ParseException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(filePath))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    lines.add(line.startsWith("﻿") ? line.substring(1) : line);   // toglie il BOM di Excel
                }
            }
        }
        if (lines.size() < 3) {
            throw new IOException(filePath + ": servono la riga dei nomi e almeno due date");
        }

        // separatore dalla prima riga
        String header = lines.get(0);
        String sep = header.contains(";") ? ";" : header.contains("\t") ? "\t" : ",";
        boolean commaDecimal = ";".equals(sep) || "\t".equals(sep);

        List<String[]> rows = new ArrayList<>();
        for (String l : lines) {
            String[] values = l.split(Pattern.quote(sep), -1);
            for (int i = 0; i < values.length; i++) {
                values[i] = values[i].replace("\"", "").trim();
            }
            rows.add(values);
        }

        // date -> anno e numero (mese o trimestre); formato riconosciuto dalla prima data
        String[] names = rows.get(0);
        int nRows = rows.size() - 1;
        int[] years = new int[nRows];
        int[] nums = new int[nRows];
        String firstDate = rows.get(1)[0];
        String format = ISTAT.matcher(firstDate).matches() ? "ISTAT"
                : DMY.matcher(firstDate).matches() ? "gg/mm/aaaa"
                : YMD.matcher(firstDate).matches() ? "aaaa-mm-gg" : null;
        if (format == null) {
            throw new ParseException(filePath + ", riga 2: formato della data non riconosciuto: '" + firstDate
                    + "' (attesi AAAAqNN, gg/mm/aaaa o aaaa-mm-gg)", 2);
        }
        for (int r = 0; r < nRows; r++) {
            String d = rows.get(r + 1)[0];
            Matcher m;
            switch (format) {
                case "ISTAT":
                    m = ISTAT.matcher(d);
                    if (m.matches()) { years[r] = Integer.parseInt(m.group(1)); nums[r] = Integer.parseInt(m.group(2)); continue; }
                    break;
                case "gg/mm/aaaa":
                    m = DMY.matcher(d);
                    if (m.matches()) { years[r] = Integer.parseInt(m.group(3)); nums[r] = Integer.parseInt(m.group(2)); continue; }
                    break;
                default:
                    m = YMD.matcher(d);
                    if (m.matches()) { years[r] = Integer.parseInt(m.group(1)); nums[r] = Integer.parseInt(m.group(2)); continue; }
            }
            throw new ParseException(filePath + ", riga " + (r + 2) + ": data '" + d + "' non nel formato " + format
                    + " delle altre date", r + 2);
        }

        // frequenza e posizione nell'anno
        TsFrequency freq;
        boolean quarterFromMonth;   // trimestre ricavato dal mese (gen-mar = I, ...)
        if ("ISTAT".equals(format)) {
            int max = 0, step = 0;
            for (int r = 0; r < nRows; r++) {
                max = Math.max(max, nums[r]);
                if (r > 0 && years[r] == years[r - 1] && step == 0) step = nums[r] - nums[r - 1];
            }
            if (step == 3) { freq = TsFrequency.Quarterly; quarterFromMonth = true; }
            else if (step == 1 && max <= 4) { freq = TsFrequency.Quarterly; quarterFromMonth = false; }
            else if (step == 1 && max <= 12) { freq = TsFrequency.Monthly; quarterFromMonth = false; }
            else throw new ParseException(filePath + ": frequenza non riconoscibile dalle date ISTAT (passo " + step + ")", 0);
        } else {
            // date di calendario: distanza in mesi tra le prime due date
            int step = (years[1] * 12 + nums[1]) - (years[0] * 12 + nums[0]);
            if (step == 1) { freq = TsFrequency.Monthly; quarterFromMonth = false; }
            else if (step == 3) { freq = TsFrequency.Quarterly; quarterFromMonth = true; }
            else throw new ParseException(filePath + ": le prime due date distano " + step
                    + " mesi: attesi 1 (mensile) o 3 (trimestrale)", 2);
        }
        for (int r = 0; r < nRows; r++) {
            if (nums[r] < 1 || nums[r] > 12) {
                throw new ParseException(filePath + ", riga " + (r + 2) + ": mese/periodo non valido in '" + rows.get(r + 1)[0] + "'", r + 2);
            }
        }

        // le date devono essere consecutive
        TsPeriod first = period(freq, years[0], nums[0], quarterFromMonth);
        for (int r = 1; r < nRows; r++) {
            TsPeriod p = period(freq, years[r], nums[r], quarterFromMonth);
            if (p.minus(first) != r) {
                throw new ParseException(filePath + ", riga " + (r + 2) + ": date non consecutive ("
                        + rows.get(r)[0] + " -> " + rows.get(r + 1)[0] + ")", r + 2);
            }
        }
        System.out.println("Dati grezzi: date " + format + ", frequenza "
                + (freq == TsFrequency.Monthly ? "mensile" : "trimestrale") + ", " + first + " - "
                + first.plus(nRows - 1) + ", " + (names.length - 1) + " serie");

        Map<String, TsData> out = new LinkedHashMap<>();
        for (int c = 1; c < names.length; c++) {
            double[] v = new double[nRows];
            int firstObs = -1, lastObs = -1;
            for (int r = 0; r < nRows; r++) {
                String[] row = rows.get(r + 1);
                String s = c < row.length ? row[c] : "";
                if (s.isEmpty() || s.equalsIgnoreCase("NA")) {
                    v[r] = Double.NaN;
                } else {
                    try {
                        v[r] = Double.parseDouble(commaDecimal ? s.replace(",", ".") : s);
                    } catch (NumberFormatException ex) {
                        throw new ParseException(filePath + ", serie " + names[c] + ", data " + row[0]
                                + ": valore non numerico '" + s + "'", r + 2);
                    }
                    if (firstObs < 0) firstObs = r;
                    lastObs = r;
                }
            }
            if (firstObs < 0) {
                continue;   // serie tutta mancante: non viene restituita
            }
            double[] values = new double[lastObs - firstObs + 1];
            System.arraycopy(v, firstObs, values, 0, values.length);
            out.put(names[c], new TsData(first.plus(firstObs), values, false));
        }
        return out;
    }

    private static TsPeriod period(TsFrequency freq, int year, int num, boolean quarterFromMonth) {
        int position = quarterFromMonth ? (num - 1) / 3 : num - 1;
        return new TsPeriod(freq, year, position);
    }
}
