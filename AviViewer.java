import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;

// ============================================================================
// LETTORE AVI UNCOMPRESSED (I420/YUV420P) A FLUSSO BYTE
//
// RandomAccessFile: permette di spostarsi avanti/indietro nel file sul disco
//   senza caricarlo in RAM. .seek(pos) salta direttamente a una posizione,
//   .getFilePointer() dice dov'è il puntatore, .read() legge solo i byte
//   che servono. È come un nastro: il file sta sul disco, noi leggiamo
//   piccoli pezzi per volta.
//
// BufferedImage: immagine raster modificabile pixel per pixel.
//   setRGB() scrive un pixel alla volta. Sta in RAM (solo 640x384 pixel,
//   circa 1 MB) ma il video originale da 67 MB no.
//
// ImageIcon / JLabel: wrapping per mostrare la BufferedImage in una finestra.
// JTextArea: componente di testo nella finestra per il log a video.
// JScrollPane: contenitore che aggiunge barre di scorrimento a JTextArea.
// ============================================================================

public class AviViewer {

    // --- Costanti derivate dall'header AVI ---
    static final int W = 640;                          // larghezza fotogramma
    static final int H = 384;                          // altezza fotogramma
    static final int FRAME_SIZE = W * H * 12 / 8;      // 368640 byte: I420 ha 12 bit/pixel

    // Riferimenti ai componenti GUI (servono static per log())
    static JLabel display;
    static JTextArea logArea;

    public static void main(String[] args) throws Exception {

        // ================================================================
        // 1) CREAZIONE FINESTRA GRAFICA
        //    JFrame = finestra, JLabel = immagine, JTextArea = log
        // ================================================================
        JFrame frame = new JFrame("AVI Viewer - cmuncompr.avi");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());

        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        display = new JLabel(new ImageIcon(img));
        display.setPreferredSize(new Dimension(W, H));
        frame.add(display, BorderLayout.CENTER);

        logArea = new JTextArea(10, 60);
        logArea.setFont(new Font("Monospaced", Font.PLAIN, 11));
        logArea.setEditable(false);
        JScrollPane sp = new JScrollPane(logArea);
        sp.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_ALWAYS);
        frame.add(sp, BorderLayout.SOUTH);

        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        // ================================================================
        // 2) APERTURA FILE SUL DISCO (NON IN RAM)
        //    RandomAccessFile("cmuncompr.avi", "r") apre in sola lettura.
        //    Il file NON viene caricato in memoria: il sistema operativo
        //    legge solo i byte che chiediamo con .read() o .seek().
        // ================================================================
        try (RandomAccessFile raf = new RandomAccessFile("cmuncompr.avi", "r")) {

            // --- RIFF header: i primi 12 byte del file ---
            byte[] buf8 = new byte[8];
            raf.read(buf8, 0, 8);
            String riffId = new String(buf8, 0, 4);
            int riffSize = readLe32(buf8, 4);
            log("RIFF '" + riffId + "' size=" + riffSize);
            // RIFF è il contenitore standard AVI.
            // I numeri tipo size sono in little-endian (byte invertiti),
            // da qui readLe32() che inverte la lettura.

            raf.read(buf8, 0, 4);
            String riffType = new String(buf8, 0, 4);
            log("Tipo: " + riffType);

            // ============================================================
            // 3) SCANSIONE CHUNK: saltiamo da un blocco all'altro
            //    Un chunk AVI è: id[4] + size[4] + data[size].
            //    Solo leggiamo l'header (8 byte) e decidiamo:
            //    - LIST → vediamo se è "movi"
            //    - altro → .seek() oltre, senza leggere i dati
            // ============================================================
            while (raf.getFilePointer() < raf.length()) {
                int r = raf.read(buf8, 0, 8);
                if (r < 8) break;
                long chunkStart = raf.getFilePointer() - 8;

                String id = new String(buf8, 0, 4);
                int size = readLe32(buf8, 4);
                int padded = size + (size % 2);    // RIFF allinea a 2 byte

                log("@" + chunkStart + " [" + id + "] size=" + size);

                if ("LIST".equals(id)) {
                    raf.read(buf8, 0, 4);
                    String type = new String(buf8, 0, 4);
                    log("  LIST type=" + type);

                    if ("movi".equals(type)) {
                        processMovi(raf, img, size - 4);
                        break;
                    }
                    raf.seek(chunkStart + 8 + size);
                    continue;
                }

                if ("idx1".equals(id)) {
                    log("  idx1 raggiunto, skip");
                    break;
                }

                raf.seek(chunkStart + 8 + padded);
            }
        }
        log("FINE.");
    }

    // ====================================================================
    // 4) LETTURA FRAME DALLA LISTA "movi" (uno per volta, NON tutti)
    //    processMovi() riceve il flusso già posizionato dentro LIST movi.
    //    Legge chunk dopo chunk: solo quelli "00dc" (video frame) vengono
    //    letti, gli altri (audio, padding) saltati via seek().
    //
    //    In RAM in ogni istante c'è SOLO il frame corrente (368 KB) +
    //    il buffer RGB (~1 MB). Il file resta sul disco.
    // ====================================================================
    static void processMovi(RandomAccessFile raf, BufferedImage img, int dataSize) throws Exception {
        byte[] buf8 = new byte[8];
        byte[] frameData = new byte[FRAME_SIZE];       // buffer per 1 frame I420
        int[] rgb = new int[W * H];                    // buffer per 1 frame RGB
        int frameNum = 0;
        long end = raf.getFilePointer() + dataSize;    // fine della lista movi

        while (raf.getFilePointer() < end && frameNum < 200) {
            long chunkStart = raf.getFilePointer();
            int r = raf.read(buf8, 0, 8);
            if (r < 8) break;
            long pos = chunkStart;

            String id = new String(buf8, 0, 4);
            int size = readLe32(buf8, 4);
            int padded = size + (size % 2);

            // LIST dentro movi? (es. "rec ") — salta
            if ("LIST".equals(id)) {
                raf.seek(pos + 8 + size);
                continue;
            }

            // "00dc" / "00db" = frame video (I420 uncompressed)
            if ("00dc".equals(id) || "00db".equals(id)) {
                long frameStart = pos + 8;

                // SEEGa all'inizio dei dati e legge SOLO questo frame
                raf.seek(frameStart);
                raf.read(frameData, 0, size);

                // Converte I420 → RGB e aggiorna l'immagine a schermo
                i420ToRgb(frameData, rgb, W, H);
                img.setRGB(0, 0, W, H, rgb, 0, W);
                display.setIcon(new ImageIcon(img));

                log("  #" + frameNum + " [" + id + "] size=" + size + " @" + frameStart);
                frameNum++;

                // Salta a inizio chunk successivo (dopo l'even-padding)
                raf.seek(pos + 8 + padded);

                // Aspetta ~33ms = ~30 fps (velocità originale del video)
                Thread.sleep(33);
            } else {
                // Chunk non video (es. audio 01wb) — salta
                raf.seek(pos + 8 + padded);
            }
        }
        log("FINE: " + frameNum + " frames letti");
    }

    // ====================================================================
    // 5) CONVERSIONE I420 (YUV420P) → RGB
    //    I420: un piano Y (luminanza) grandezza intera, poi U e V
    //    (crominanza) a metà risoluzione. Ogni blocco 2×2 di pixel condivide
    //    gli stessi U,V. La conversione è una formula lineare standard.
    // ====================================================================
    static void i420ToRgb(byte[] yuv, int[] rgb, int w, int h) {
        int hw = w / 2, hh = h / 2;
        int ySize = w * h;
        int uOff = ySize;                              // U inizia dopo Y
        int vOff = ySize + hw * hh;                    // V inizia dopo U

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int yi = y * w + x;
                int ui = (y / 2) * hw + (x / 2);       // U e V sono 1/4
                int Y = yuv[yi] & 0xFF;
                int U = yuv[uOff + ui] & 0xFF;
                int V = yuv[vOff + ui] & 0xFF;

                // Formula YUV→RGB con shift a 8 bit (evita float)
                int r = clamp(Y + ((359 * (V - 128)) >> 8));
                int g = clamp(Y - ((88 * (U - 128) + 183 * (V - 128)) >> 8));
                int b = clamp(Y + ((454 * (U - 128)) >> 8));

                rgb[yi] = (r << 16) | (g << 8) | b;    // impacchetta in int ARGB
            }
        }
    }

    // Satura un intero nel range 0-255
    static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    // Legge 4 byte in little-endian (Intel) → int
    static int readLe32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off+1] & 0xFF) << 8)
             | ((b[off+2] & 0xFF) << 16) | ((b[off+3] & 0xFF) << 24);
    }

    // Stampa su stdout E sulla JTextArea della finestra
    static void log(String s) {
        System.out.println(s);
        if (logArea != null) {
            logArea.append(s + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }
    }
}
