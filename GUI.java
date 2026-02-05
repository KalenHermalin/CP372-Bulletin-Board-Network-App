import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;

public class GUI implements ActionListener {

    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;

    private int boardWidth;
    private int boardHeight;
    private int noteWidth;
    private int noteHeight;
    private List<String> validColors;

    private JFrame login;
    private JTextField ipField;
    private JTextField portField;
    private JButton connectButton;
    private JLabel statusLabel;

    // ====== Visual Data Models (client-side) ======
    private static class NoteDataModel {
        int x, y, w, h;
        String color;
        String message;

        NoteDataModel(int x, int y, int w, int h, String color, String message) {
            this.x = x; this.y = y; this.w = w; this.h = h;
            this.color = color; this.message = message;
        }

        boolean contains(int px, int py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private static class PinDataModel {
        int x, y;
        PinDataModel(int x, int y) { this.x = x; this.y = y; }
    }

    // ====== Main app window ======
    class MainFrame extends JFrame implements ActionListener {

        private JPanel topBar;
        private JTextArea outputArea;
        private BoardPanel boardPanel;

        // Buttons
        private JButton blue;
        private JButton red;
        private JButton yellow;
        private JButton get;
        private JButton getPins;
        private JButton pin;
        private JButton unpin;
        private JButton shake;
        private JButton clear;
        private JButton refresh;
        private JButton disconnect;

        // Current board state (from server)
        private final List<NoteDataModel> notes = new ArrayList<>();
        private final List<PinDataModel> pins = new ArrayList<>();

        public MainFrame(Socket socket, BufferedReader in, PrintWriter out,
                         int boardWidth, int boardHeight, int noteWidth, int noteHeight, List<String> validColors) {
            setTitle("Bulletin Board");
            setSize(1200, 700);
            setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            setLayout(new BorderLayout());
            setLocationRelativeTo(null);

            // ===== Top bar =====
            topBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
            topBar.setBorder(BorderFactory.createEtchedBorder());

            // POST color buttons (hardcoded like your original; uses action command POST:<color>)
            blue = createPostButton("blue", "#36b8f5");
            red = createPostButton("red", "#eb4034");
            yellow = createPostButton("yellow", "#deeb34");
            topBar.add(blue);
            topBar.add(red);
            topBar.add(yellow);

            // Commands
            get = createCommandButton("GET", "GET");
            getPins = createCommandButton("GET_PINS", "GET PINS");
            pin = createCommandButton("PIN", "PIN");
            unpin = createCommandButton("UNPIN", "UNPIN");
            shake = createCommandButton("SHAKE", "SHAKE");
            clear = createCommandButton("CLEAR", "CLEAR");
            refresh = createCommandButton("REFRESH", "REFRESH");
            disconnect = createCommandButton("DISCONNECT", "DISC");

            //============Add Buttons (topBar)=============
            topBar.add(get);
            topBar.add(getPins);
            topBar.add(pin);
            topBar.add(unpin);
            topBar.add(shake);
            topBar.add(clear);
            topBar.add(refresh);
            topBar.add(disconnect);

            add(topBar, BorderLayout.NORTH);

            // ===== Split: left board, right output =====
            boardPanel = new BoardPanel(boardWidth, boardHeight, noteWidth, noteHeight, notes, pins);
            boardPanel.setPreferredSize(new Dimension(800, 600));

            // Optional: click-to-pin/unpin directly on the board:
            // Left click -> PIN at clicked coordinate, Right click -> UNPIN at clicked coordinate
            boardPanel.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    int bx = boardPanel.pixelToBoardX(e.getX());
                    int by = boardPanel.pixelToBoardY(e.getY());
                    if (bx < 0 || by < 0) return;

                    if (SwingUtilities.isLeftMouseButton(e)) {
                        runNetworkTask(() -> {
                            sendAndLogSingleLine("PIN " + bx + " " + by);
                            refreshBoard();
                        });
                    } else if (SwingUtilities.isRightMouseButton(e)) {
                        runNetworkTask(() -> {
                            sendAndLogSingleLine("UNPIN " + bx + " " + by);
                            refreshBoard();
                        });
                    }
                }
            });

            outputArea = new JTextArea();
            outputArea.setEditable(false);
            outputArea.setLineWrap(true);
            outputArea.setWrapStyleWord(true);

            JScrollPane outScroll = new JScrollPane(outputArea);
            outScroll.setPreferredSize(new Dimension(380, 600));

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, boardPanel, outScroll);
            split.setResizeWeight(0.70);
            add(split, BorderLayout.CENTER);

            log("Connected.");
            log("Board: " + boardWidth + "x" + boardHeight + " | Note: " + noteWidth + "x" + noteHeight);
            log("Colors: " + validColors);

            // Initial fetch
            runNetworkTask(this::refreshBoard);
        }

        private JButton createCommandButton(String actionCommand, String text) {
            JButton b = new JButton(text);
            b.setFocusable(false);
            b.setActionCommand(actionCommand);
            b.addActionListener(this);
            return b;
        }

        private JButton createPostButton(String colorName, String hex) {
            JButton b = new JButton("POST");
            b.setBackground(Color.decode(hex));
            b.setOpaque(true);
            b.setBorderPainted(false);
            b.setFocusable(false);
            b.setActionCommand("POST:" + colorName);
            b.addActionListener(this);
            return b;
        }

        private void log(String s) {
            SwingUtilities.invokeLater(() -> {
                outputArea.append(s + "\n");
                outputArea.setCaretPosition(outputArea.getDocument().getLength());
            });
        }

        private void runNetworkTask(Runnable r) {
            new Thread(r, "network-task").start();
        }

        private String readLineOrThrow() throws IOException {
            String line = in.readLine();
            if (line == null) throw new IOException("Server disconnected.");
            return line;
        }

        // Reads server framed responses:
        // FOUND n + n lines OR PIN_COUNT n + n lines OR single line
        private List<String> readFramedResponse() throws IOException {
            String first = readLineOrThrow();
            List<String> lines = new ArrayList<>();
            lines.add(first);

            if (first.startsWith("FOUND ")) {
                int n = Integer.parseInt(first.substring(6).trim());
                for (int i = 0; i < n; i++) lines.add(readLineOrThrow());
            } else if (first.startsWith("PIN_COUNT ")) {
                int n = Integer.parseInt(first.substring(10).trim());
                for (int i = 0; i < n; i++) lines.add(readLineOrThrow());
            }
            return lines;
        }

        // ----- Commands -----

        private void doPost(String colorName) {
            String xStr = JOptionPane.showInputDialog(this, "Enter X coordinate:");
            if (xStr == null) return;
            String yStr = JOptionPane.showInputDialog(this, "Enter Y coordinate:");
            if (yStr == null) return;
            String message = JOptionPane.showInputDialog(this, "Enter message:");
            if (message == null) return;

            xStr = xStr.trim();
            yStr = yStr.trim();
            message = message.trim();

            if (message.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Message cannot be empty.", "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }

            int x, y;
            try {
                x = Integer.parseInt(xStr);
                y = Integer.parseInt(yStr);
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "X and Y must be integers.", "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }

            // Optional: validate color from server handshake list
            if (validColors != null && !validColors.isEmpty() && !validColors.contains(colorName)) {
                JOptionPane.showMessageDialog(this,
                        "Color '" + colorName + "' not allowed by server.\nAllowed: " + validColors,
                        "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }

            String cmd = "POST " + x + " " + y + " " + colorName + " " + message;

            runNetworkTask(() -> {
                sendAndLogSingleLine(cmd);
                refreshBoard();
            });
        }

        private void doGetDialog() {
            JTextField colorField = new JTextField();
            JTextField containsXField = new JTextField();
            JTextField containsYField = new JTextField();
            JTextField refersToField = new JTextField();

            JPanel panel = new JPanel(new GridLayout(0, 2, 8, 8));
            panel.add(new JLabel("color (optional):"));
            panel.add(colorField);
            panel.add(new JLabel("contains x (optional):"));
            panel.add(containsXField);
            panel.add(new JLabel("contains y (optional):"));
            panel.add(containsYField);
            panel.add(new JLabel("refersTo substring (optional):"));
            panel.add(refersToField);

            int result = JOptionPane.showConfirmDialog(this, panel, "GET Notes", JOptionPane.OK_CANCEL_OPTION);
            if (result != JOptionPane.OK_OPTION) return;

            String cmd = "GET";
            String c = colorField.getText().trim();
            String cx = containsXField.getText().trim();
            String cy = containsYField.getText().trim();
            String r = refersToField.getText().trim();

            if (!c.isEmpty()) cmd += " color=" + c;

            if (!cx.isEmpty() || !cy.isEmpty()) {
                try {
                    int x = Integer.parseInt(cx);
                    int y = Integer.parseInt(cy);
                    cmd += " contains=" + x + " " + y;
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(this, "contains x/y must both be integers.", "Error", JOptionPane.ERROR_MESSAGE);
                    return;
                }
            }

            if (!r.isEmpty()) cmd += " refersTo=" + r;

            String finalCmd = cmd;
            runNetworkTask(() -> {
                try {
                    out.println(finalCmd);
                    log(">> " + finalCmd);
                    List<String> lines = readFramedResponse();
                    for (String line : lines) log("<< " + line);

                    // ALSO update visuals if this was a note query:
                    // If you want visuals to reflect filters, parse these results into "notes"
                    List<NoteDataModel> filtered = parseFoundNotes(lines);
                    synchronized (notes) {
                        notes.clear();
                        notes.addAll(filtered);
                    }
                    boardPanel.repaint();

                } catch (IOException ex) {
                    SwingUtilities.invokeLater(() ->
                            JOptionPane.showMessageDialog(this, "Network error: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE)
                    );
                }
            });
        }

        private void doPinDialog(String cmdName) {
            JTextField xField = new JTextField();
            JTextField yField = new JTextField();

            JPanel panel = new JPanel(new GridLayout(0, 2, 8, 8));
            panel.add(new JLabel("x:"));
            panel.add(xField);
            panel.add(new JLabel("y:"));
            panel.add(yField);

            int result = JOptionPane.showConfirmDialog(this, panel, cmdName, JOptionPane.OK_CANCEL_OPTION);
            if (result != JOptionPane.OK_OPTION) return;

            int x, y;
            try {
                x = Integer.parseInt(xField.getText().trim());
                y = Integer.parseInt(yField.getText().trim());
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "x and y must be integers.", "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }

            String cmd = cmdName + " " + x + " " + y;

            runNetworkTask(() -> {
                sendAndLogSingleLine(cmd);
                refreshBoard();
            });
        }

        private void doSimpleCommand(String cmd) {
            int confirm = JOptionPane.showConfirmDialog(this, "Run " + cmd + "?", cmd, JOptionPane.OK_CANCEL_OPTION);
            if (confirm != JOptionPane.OK_OPTION) return;

            runNetworkTask(() -> {
                sendAndLogSingleLine(cmd);
                refreshBoard();
            });
        }

        private void doDisconnect() {
            runNetworkTask(() -> {
                try {
                    out.println("DISCONNECT");
                    log(">> DISCONNECT");
                    try {
                        String response = readLineOrThrow();
                        log("<< " + response);
                    } catch (IOException ignored) { }
                } finally {
                    try { socket.close(); } catch (Exception ignored) { }
                    SwingUtilities.invokeLater(() -> {
                        dispose();
                        new GUI();
                    });
                }
            });
        }

        // Sends a command that returns ONE line (OK / ERROR...)
        private void sendAndLogSingleLine(String cmd) {
            try {
                out.println(cmd);
                log(">> " + cmd);
                String response = readLineOrThrow();
                log("<< " + response);

                if (response.startsWith("ERROR")) {
                    SwingUtilities.invokeLater(() ->
                            JOptionPane.showMessageDialog(this, response, "Server Error", JOptionPane.ERROR_MESSAGE)
                    );
                }
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() ->
                        JOptionPane.showMessageDialog(this, "Network error: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE)
                );
            }
        }

        // Pull ALL notes and pins and repaint board
        private void refreshBoard() {
            try {
                // 1) GET all notes
                out.println("GET");
                log(">> GET");
                List<String> noteLines = readFramedResponse();
                for (String line : noteLines) log("<< " + line);

                List<NoteDataModel> newNotes = parseFoundNotes(noteLines);

                // 2) GET all pins
                out.println("GET PINS");
                log(">> GET PINS");
                List<String> pinLines = readFramedResponse();
                for (String line : pinLines) log("<< " + line);

                List<PinDataModel> newPins = parsePins(pinLines);

                synchronized (notes) {
                    notes.clear();
                    notes.addAll(newNotes);
                }
                synchronized (pins) {
                    pins.clear();
                    pins.addAll(newPins);
                }

                boardPanel.repaint();

            } catch (IOException ex) {
                SwingUtilities.invokeLater(() ->
                        JOptionPane.showMessageDialog(this, "Refresh failed: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE)
                );
            }
        }

        // Parse:
        // FOUND n
        // x y w h color message...
        private List<NoteDataModel> parseFoundNotes(List<String> lines) {
            List<NoteDataModel> outNotes = new ArrayList<>();
            if (lines.isEmpty()) return outNotes;
            String header = lines.get(0);
            if (!header.startsWith("FOUND ")) return outNotes;

            for (int i = 1; i < lines.size(); i++) {
                String s = lines.get(i).trim();

                // Split into at most 6 parts:
                // x y w h color (rest-of-line = message)
                String[] parts = s.split("\\s+", 6);
                if (parts.length < 6) continue;

                try {
                    int x = Integer.parseInt(parts[0]);
                    int y = Integer.parseInt(parts[1]);
                    int w = Integer.parseInt(parts[2]);
                    int h = Integer.parseInt(parts[3]);
                    String color = parts[4];
                    String msg = parts[5];

                    outNotes.add(new NoteDataModel(x, y, w, h, color, msg));
                } catch (Exception ignored) {}
            }
            return outNotes;
        }

        // Parse:
        // PIN_COUNT n
        // x y
        private List<PinDataModel> parsePins(List<String> lines) {
            List<PinDataModel> outPins = new ArrayList<>();
            if (lines.isEmpty()) return outPins;
            String header = lines.get(0);
            if (!header.startsWith("PIN_COUNT ")) return outPins;

            for (int i = 1; i < lines.size(); i++) {
                String s = lines.get(i).trim();
                String[] parts = s.split("\\s+");
                if (parts.length != 2) continue;
                try {
                    int x = Integer.parseInt(parts[0]);
                    int y = Integer.parseInt(parts[1]);
                    outPins.add(new PinDataModel(x, y));
                } catch (Exception ignored) { }
            }
            return outPins;
        }

        // Helper: find position of the nth space in a string (0-based count of spaces)
        private int nthIndexOf(String s, char ch, int n) {
            int count = 0;
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) == ch) {
                    if (count == n) return i;
                    count++;
                }
            }
            return -1;
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            String ac = e.getActionCommand();

            if (ac != null && ac.startsWith("POST:")) {
                String colorName = ac.substring("POST:".length());
                doPost(colorName);
                return;
            }

            switch (ac) {
                case "GET":
                    doGetDialog();
                    break;
                case "GET_PINS":
                    runNetworkTask(() -> {
                        try {
                            out.println("GET PINS");
                            log(">> GET PINS");
                            List<String> lines = readFramedResponse();
                            for (String line : lines) log("<< " + line);

                            List<PinDataModel> newPins = parsePins(lines);
                            synchronized (pins) {
                                pins.clear();
                                pins.addAll(newPins);
                            }
                            boardPanel.repaint();
                        } catch (IOException ex) {
                            SwingUtilities.invokeLater(() ->
                                    JOptionPane.showMessageDialog(this, "Network error: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE)
                            );
                        }
                    });
                    break;
                case "PIN":
                    doPinDialog("PIN");
                    break;
                case "UNPIN":
                    doPinDialog("UNPIN");
                    break;
                case "SHAKE":
                    doSimpleCommand("SHAKE");
                    break;
                case "CLEAR":
                    doSimpleCommand("CLEAR");
                    break;
                case "REFRESH":
                    runNetworkTask(this::refreshBoard);
                    break;
                case "DISCONNECT":
                    doDisconnect();
                    break;
            }
        }
    }

    // ====== Visual Board Panel ======
    static class BoardPanel extends JPanel {

        private final int boardW;
        private final int boardH;
        private final int noteW;
        private final int noteH;
        private final List<NoteDataModel> notes;
        private final List<PinDataModel> pins;

        BoardPanel(int boardW, int boardH, int noteW, int noteH, List<NoteDataModel> notes, List<PinDataModel> pins) {
            this.boardW = boardW;
            this.boardH = boardH;
            this.noteW = noteW;
            this.noteH = noteH;
            this.notes = notes;
            this.pins = pins;

            setBackground(new Color(245, 245, 245));
            setBorder(BorderFactory.createTitledBorder("Board (Left click: PIN, Right click: UNPIN)"));
        }

        int pixelToBoardX(int px) {
            Insets ins = getInsets();
            int w = getWidth() - ins.left - ins.right;
            if (w <= 0) return -1;
            double sx = (double) w / boardW;
            int x = (int) Math.floor((px - ins.left) / sx);
            if (x < 0 || x >= boardW) return -1;
            return x;
        }

        int pixelToBoardY(int py) {
            Insets ins = getInsets();
            int h = getHeight() - ins.top - ins.bottom;
            if (h <= 0) return -1;
            double sy = (double) h / boardH;
            int y = (int) Math.floor((py - ins.top) / sy);
            if (y < 0 || y >= boardH) return -1;
            return y;
        }

        private Color colorFromName(String name) {
            if (name == null) return Color.LIGHT_GRAY;
            switch (name.toLowerCase()) {
                case "blue": return new Color(0x36b8f5);
                case "green": return new Color(0x3ae840);
                case "yellow": return new Color(0xdeeb34);
                case "red": return Color.RED;
                case "white": return Color.WHITE;
                case "black": return Color.BLACK;
                case "gray": return Color.GRAY;
                default: return new Color(220, 220, 220);
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);

            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

                Insets ins = getInsets();
                int W = getWidth() - ins.left - ins.right;
                int H = getHeight() - ins.top - ins.bottom;

                // Scale factors
                double sx = (double) W / boardW;
                double sy = (double) H / boardH;

                // Draw board boundary
                g2.setColor(Color.DARK_GRAY);
                g2.drawRect(ins.left, ins.top, W - 1, H - 1);

                // Copy lists safely (avoid concurrent modification)
                List<NoteDataModel> noteCopy;
                List<PinDataModel> pinCopy;
                synchronized (notes) { noteCopy = new ArrayList<>(notes); }
                synchronized (pins) { pinCopy = new ArrayList<>(pins); }

                // Draw notes
                for (NoteDataModel n : noteCopy) {
                    int rx = ins.left + (int) Math.round(n.x * sx);
                    int ry = ins.top + (int) Math.round(n.y * sy);
                    int rw = (int) Math.round(n.w * sx);
                    int rh = (int) Math.round(n.h * sy);

                    // Fill
                    g2.setColor(colorFromName(n.color));
                    g2.fillRect(rx, ry, rw, rh);

                    // Determine if pinned (any pin inside)
                    boolean pinned = false;
                    for (PinDataModel p : pinCopy) {
                        if (n.contains(p.x, p.y)) { pinned = true; break; }
                    }

                    // Border
                    g2.setColor(Color.BLACK);
                    Stroke old = g2.getStroke();
                    if (pinned) g2.setStroke(new BasicStroke(3f));
                    g2.drawRect(rx, ry, rw, rh);
                    g2.setStroke(old);

                    // Message text (basic)
                    g2.setColor(Color.BLACK);
                    drawWrappedText(g2, n.message, rx + 6, ry + 16, Math.max(10, rw - 12), Math.max(10, rh - 12));
                }

                // Draw pins (small dots)
                g2.setColor(Color.BLACK);
                for (PinDataModel p : pinCopy) {
                    int cx = ins.left + (int) Math.round((p.x + 0.5) * sx);
                    int cy = ins.top + (int) Math.round((p.y + 0.5) * sy);
                    int r = 4;
                    g2.fillOval(cx - r, cy - r, r * 2, r * 2);
                }

            } finally {
                g2.dispose();
            }
        }

        private void drawWrappedText(Graphics2D g2, String text, int x, int y, int maxW, int maxH) {
            if (text == null) return;

            FontMetrics fm = g2.getFontMetrics();
            int lineH = fm.getHeight();
            int yy = y;

            String[] words = text.split("\\s+");
            StringBuilder line = new StringBuilder();

            for (String word : words) {
                String test = line.length() == 0 ? word : line + " " + word;

                if (fm.stringWidth(test) <= maxW) {
                    line.setLength(0);
                    line.append(test);
                } else {
                    // draw current line if not empty
                    if (line.length() > 0) {
                        g2.drawString(line.toString(), x, yy);
                        yy += lineH;
                    }

                    // start new line with current word
                    line.setLength(0);
                    line.append(word);

                    // stop if vertical space exceeded
                    if (yy + lineH > y + maxH)
                        return;
                }
            }

            // draw last line
            if (line.length() > 0 && yy + lineH <= y + maxH) {
                g2.drawString(line.toString(), x, yy);
            }
        }
    }

    // ====== Login window ======

    public GUI() {
        login = new JFrame("Bulletin Board Client");
        login.setSize(400, 200);
        login.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        ipField = new JTextField("127.0.0.1");
        portField = new JTextField("8888");
        connectButton = new JButton("Connect");
        statusLabel = new JLabel("Disconnected");

        connectButton.addActionListener(this);

        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel("Server IP:"));
        panel.add(ipField);
        panel.add(new JLabel("Port:"));
        panel.add(portField);
        panel.add(connectButton);
        panel.add(statusLabel);

        login.add(panel);
        login.setVisible(true);
    }

    private void connect() {
        try {
            String host = ipField.getText().trim();
            int port = Integer.parseInt(portField.getText().trim());

            socket = new Socket(host, port);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            // Read handshake from server
            String handshake = in.readLine();
            if (handshake == null) throw new IOException("No handshake received");

            parseHandshake(handshake);

            statusLabel.setText("Connected");
            login.dispose();

            MainFrame mainframe = new MainFrame(socket, in, out, boardWidth, boardHeight, noteWidth, noteHeight, validColors);
            mainframe.setVisible(true);

        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(null, "Port must be a number", "Error", JOptionPane.ERROR_MESSAGE);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(null, "Connection failed: " + e.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void parseHandshake(String handshake) {
        // safer split for multiple spaces
        String[] tokens = handshake.trim().split("\\s+");

        boardWidth = Integer.parseInt(tokens[0]);
        boardHeight = Integer.parseInt(tokens[1]);
        noteWidth = Integer.parseInt(tokens[2]);
        noteHeight = Integer.parseInt(tokens[3]);

        validColors = new ArrayList<>();
        for (int i = 4; i < tokens.length; i++) validColors.add(tokens[i]);

        System.out.println("Board: " + boardWidth + "x" + boardHeight);
        System.out.println("Note size: " + noteWidth + "x" + noteHeight);
        System.out.println("Colors: " + validColors);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(GUI::new);
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (e.getSource() == connectButton) connect();
    }
}