package test;

import javax.sound.sampled.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Base64;

public class ChatClientGUI extends JFrame {
    private JPanel chatPanel;
    private JTextField messageField;
    private JButton sendBtn, connectBtn, imageBtn, recordBtn, fileBtn;
    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private String name;
    private boolean connected = false, recording = false;
    private DefaultListModel<String> userListModel = new DefaultListModel<>();
    private JList<String> userList = new JList<>(userListModel);
    private final List<File> tempFiles = new CopyOnWriteArrayList<>();

    // Audio
    private TargetDataLine micLine;
    private ByteArrayOutputStream audioRecorder;
    private javax.swing.Timer recordTimer;
    private int recordSeconds = 0;
    private Clip currentClip = null;

    private static final Color BG = new Color(250, 250, 252);
    private static final Color PRIMARY = new Color(0, 122, 255);
    private static final Color ACCENT = new Color(255, 69, 58);
    private static final Color MINE = new Color(0, 122, 255);
    private static final Color OTHER = Color.WHITE;

    public ChatClientGUI() {
        setTitle("Chat • Non connecté");
        setSize(600, 500);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout());
        getContentPane().setBackground(BG);

        // Header
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(PRIMARY);
        header.setBorder(new EmptyBorder(12, 16, 12, 16));
        header.add(new JLabel("Super Chat", JLabel.LEFT), BorderLayout.WEST);
        connectBtn = new JButton("Se connecter");
        connectBtn.setBackground(PRIMARY.darker());
        connectBtn.setForeground(Color.WHITE);
        header.add(connectBtn, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        // Chat area
        chatPanel = new JPanel();
        chatPanel.setLayout(new BoxLayout(chatPanel, BoxLayout.Y_AXIS));
        chatPanel.setBackground(BG);
        JScrollPane scroll = new JScrollPane(chatPanel);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);

        // User list
        JPanel userPanel = new JPanel(new BorderLayout());
        userPanel.setPreferredSize(new Dimension(180, 0));
        userPanel.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, new Color(229, 231, 235)));
        userPanel.add(new JLabel("En ligne", JLabel.CENTER), BorderLayout.NORTH);
        userPanel.add(new JScrollPane(userList), BorderLayout.CENTER);
        add(userPanel, BorderLayout.EAST);

        // Input
        messageField = new JTextField();
        messageField.setEnabled(false);
        sendBtn = new JButton("Envoyer");
        sendBtn.setEnabled(false);
        imageBtn = new JButton("Photo");
        recordBtn = new JButton("Micro");
        fileBtn = new JButton("Fichier");
        imageBtn.setEnabled(false);
        recordBtn.setEnabled(false);
        fileBtn.setEnabled(false);

        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        tools.setBackground(BG);
        tools.add(imageBtn);
        tools.add(recordBtn);
        tools.add(fileBtn);

        JPanel input = new JPanel(new BorderLayout(8, 0));
        input.setBorder(new EmptyBorder(12, 12, 12, 12));
        input.setBackground(BG);
        input.add(tools, BorderLayout.WEST);
        input.add(messageField, BorderLayout.CENTER);
        input.add(sendBtn, BorderLayout.EAST);
        add(input, BorderLayout.SOUTH);

        // Actions
        connectBtn.addActionListener(e -> connect());
        sendBtn.addActionListener(e -> send());
        messageField.addActionListener(e -> send());
        imageBtn.addActionListener(e -> sendImage());
        recordBtn.addActionListener(e -> {
            if (!recording) startRecording();
            else stopRecordingAndSend();
        });
        fileBtn.addActionListener(e -> sendFile());

        userList.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (connected && e.getClickCount() == 1) {
                    String u = userList.getSelectedValue();
                    if (u != null && !u.equals(name)) {
                        messageField.setText("@" + u + " ");
                        messageField.requestFocus();
                    }
                }
            }
        });

        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                cleanup();
                disconnect();
            }
        });

        setLocationRelativeTo(null);
        setVisible(true);
    }

    private void connect() {
        if (connected) return;
        name = JOptionPane.showInputDialog("Entrez votre nom :");
        if (name == null || name.trim().isEmpty()) return;

        try {
            socket = new Socket("127.0.0.1", 5005);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            out = new PrintWriter(socket.getOutputStream(), true);
            connected = true;
            setTitle("Chat • " + name);
            enableInput(true);
            system("Connecté");
            new Thread(this::listen).start();
            out.println(name);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Serveur non trouvé");
        }
    }

    private void listen() {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("USERS_UPDATE")) updateUsers(line);
                else if (line.startsWith("IMG_FROM:")) showImage(line);
                else if (line.startsWith("AUDIO_FROM:")) playAudio(line);
                else if (line.startsWith("FILE_FROM:")) showFile(line);
                else message(line, false);
            }
        } catch (IOException e) {
            system("Déconnecté");
        } finally {
            disconnect();
        }
    }

    private void send() {
        String msg = messageField.getText().trim();
        if (!connected || msg.isEmpty()) return;
        out.println(msg);
        message(name + " : " + msg, true);
        messageField.setText("");
    }

    private void sendImage() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Images", "jpg", "png", "gif"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            new Thread(() -> {
                try {
                    byte[] data = Files.readAllBytes(fc.getSelectedFile().toPath());
                    String b64 = Base64.getEncoder().encodeToString(data);
                    String text = messageField.getText().trim();
                    String to = getRecipient(text);
                    if (to != null) {
                        out.println("PRIVATE_IMAGE:" + to + ":" + b64);
                        image("[Privé → " + to + "]", data, true);
                        messageField.setText("");
                    } else {
                        out.println("IMAGE:" + b64);
                        image(name, data, true);
                    }
                } catch (Exception ex) {
                    system("Échec image");
                }
            }).start();
        }
    }

    private void sendFile() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = fc.getSelectedFile();
            if (f.length() > 25 * 1024 * 1024) {
                JOptionPane.showMessageDialog(this, "Max 25 Mo");
                return;
            }
            new Thread(() -> {
                try {
                    byte[] data = Files.readAllBytes(f.toPath());
                    String b64 = Base64.getEncoder().encodeToString(data);
                    String text = messageField.getText().trim();
                    String to = getRecipient(text);
                    if (to != null) {
                        out.println("PRIVATE_FILE:" + to + ":" + b64 + ":" + f.getName());
                        file("[Privé → " + to + "]", f.getName(), data, true);
                        messageField.setText("");
                    } else {
                        out.println("FILE:" + b64 + ":" + f.getName());
                        file(name, f.getName(), data, true);
                    }
                } catch (Exception ex) {
                    system("Échec fichier");
                }
            }).start();
        }
    }

    // === ENREGISTREMENT AUDIO ===
    private void startRecording() {
        if (recording) return;

        try {
            AudioFormat format = new AudioFormat(44100, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                system("Micro non supporté");
                return;
            }

            micLine = (TargetDataLine) AudioSystem.getLine(info);
            micLine.open(format);
            micLine.start();

            audioRecorder = new ByteArrayOutputStream();
            recording = true;
            recordSeconds = 0;

            recordBtn.setText("00:00");
            recordBtn.setBackground(ACCENT);
            recordBtn.setForeground(Color.WHITE);
            enableInput(false);

            recordTimer = new javax.swing.Timer(1000, e -> {
                recordSeconds++;
                int m = recordSeconds / 60;
                int s = recordSeconds % 60;
                recordBtn.setText(String.format("%02d:%02d", m, s));
            });
            recordTimer.start();

            new Thread(() -> {
                byte[] buffer = new byte[1024];
                while (recording && micLine.isOpen()) {
                    int read = micLine.read(buffer, 0, buffer.length);
                    if (read > 0) audioRecorder.write(buffer, 0, read);
                }
            }).start();

            system("Enregistrement...");
        } catch (Exception ex) {
            system("Micro occupé");
            stopRecordingAndSend();
        }
    }

    private void stopRecordingAndSend() {
        if (!recording) return;

        recording = false;
        if (recordTimer != null) recordTimer.stop();

        recordBtn.setText("Micro");
        recordBtn.setBackground(BG);
        recordBtn.setForeground(Color.BLACK);

        if (micLine != null) {
            micLine.stop();
            micLine.close();
            micLine = null;
        }

        enableInput(true);

        byte[] rawData = audioRecorder.toByteArray();
        if (rawData.length < 2000) {
            system("Audio trop court");
            return;
        }

        byte[] wavData = createWavFile(rawData, 44100, 1, 16);
        String b64 = Base64.getEncoder().encodeToString(wavData);

        String text = messageField.getText().trim();
        String to = getRecipient(text);

        if (to != null) {
            out.println("PRIVATE_AUDIO:" + to + ":" + b64);
            playAudio("AUDIO_FROM:" + name + " (privé → " + to + "):" + b64);
            messageField.setText("");
        } else {
            out.println("AUDIO:" + b64);
            playAudio("AUDIO_FROM:" + name + ":" + b64);
        }

        system("Vocal envoyé" + (to != null ? " à @" + to : ""));
    }

    private byte[] createWavFile(byte[] data, int sampleRate, int channels, int bitsPerSample) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int blockAlign = channels * bitsPerSample / 8;
        int dataSize = data.length;
        int fileSize = dataSize + 36;

        try {
            writeString(out, "RIFF");
            writeInt(out, fileSize);
            writeString(out, "WAVE");
            writeString(out, "fmt ");
            writeInt(out, 16);
            writeShort(out, (short) 1);
            writeShort(out, (short) channels);
            writeInt(out, sampleRate);
            writeInt(out, byteRate);
            writeShort(out, (short) blockAlign);
            writeShort(out, (short) bitsPerSample);
            writeString(out, "data");
            writeInt(out, dataSize);
            out.write(data);
        } catch (IOException ignored) {}
        return out.toByteArray();
    }

    private void writeString(ByteArrayOutputStream out, String s) throws IOException {
        out.write(s.getBytes());
    }

    private void writeInt(ByteArrayOutputStream out, int v) throws IOException {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }

    private void writeShort(ByteArrayOutputStream out, short v) throws IOException {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    // === LECTURE AUDIO ===
    private void playAudio(String line) {
        String[] parts = line.split(":", 3);
        if (parts.length < 3) return;

        byte[] wavData = Base64.getDecoder().decode(parts[2]);
        String sender = parts[1];

        File tempFile = null;
        try {
            tempFile = File.createTempFile("audio_", ".wav");
            tempFile.deleteOnExit();
            Files.write(tempFile.toPath(), wavData);
            tempFiles.add(tempFile);
        } catch (Exception e) {
            system("Erreur audio");
            return;
        }

        JPanel panel = new JPanel(new BorderLayout(8, 0));
        panel.setOpaque(false);

        JLabel label = new JLabel(sender + " ");
        JButton playBtn = new JButton("Lire");
      
      
        playBtn.setBackground(PRIMARY);
        playBtn.setForeground(Color.WHITE);
        playBtn.setFocusPainted(false);

        final File audioFile = tempFile;
        final boolean[] isPlaying = {false};

        playBtn.addActionListener(e -> {
            if (isPlaying[0]) {
                stopCurrentAudio();
                playBtn.setText("Lire");
                isPlaying[0] = false;
            } else {
                stopCurrentAudio();
                new Thread(() -> {
                    try (AudioInputStream ais = AudioSystem.getAudioInputStream(audioFile)) {
                        Clip clip = AudioSystem.getClip();
                        clip.open(ais);
                        currentClip = clip;

                        FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
                      
                        SwingUtilities.invokeLater(() -> {
                            playBtn.setText("Stop");
                            isPlaying[0] = true;
                        });

                        clip.start();
                        clip.addLineListener(ev -> {
                            if (ev.getType() == LineEvent.Type.STOP || ev.getType() == LineEvent.Type.CLOSE) {
                                clip.close();
                                SwingUtilities.invokeLater(() -> {
                                    playBtn.setText("Lire");
                                    isPlaying[0] = false;
                                });
                            }
                        });
                    } catch (Exception ex) {
                        SwingUtilities.invokeLater(() -> system("Erreur lecture"));
                    }
                }).start();
            }
        });

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        controls.setOpaque(false);
        controls.add(playBtn);
    
    
        panel.add(label, BorderLayout.WEST);
        panel.add(controls, BorderLayout.CENTER);
        addToChat(panel, false);
    }

    private void stopCurrentAudio() {
        if (currentClip != null && currentClip.isRunning()) {
            currentClip.stop();
            currentClip.close();
            currentClip = null;
        }
    }

    private void showImage(String line) {
        String[] p = line.split(":", 3);
        if (p.length < 3) return;
        byte[] img = Base64.getDecoder().decode(p[2]);
        ImageIcon icon = new ImageIcon(img);
        Image scaled = icon.getImage().getScaledInstance(280, -1, Image.SCALE_SMOOTH);
        JLabel label = new JLabel(new ImageIcon(scaled));
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel(p[1], JLabel.CENTER));
        panel.add(label);
        addToChat(panel, false);
    }

    private void showFile(String line) {
        String[] p = line.split(":", 4);
        if (p.length < 4) return;
        byte[] data = Base64.getDecoder().decode(p[2]);
        JButton btn = new JButton(p[3] + " (" + (data.length / 1024) + " KB)");
        btn.addActionListener(e -> {
            JFileChooser saver = new JFileChooser();
            saver.setSelectedFile(new File(p[3]));
            if (saver.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
                try {
                    Files.write(saver.getSelectedFile().toPath(), data);
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(this, "Erreur");
                }
            }
        });
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        panel.add(new JLabel(p[1] + " :"));
        panel.add(btn);
        addToChat(panel, false);
    }

    private void message(String text, boolean mine) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBackground(mine ? MINE : OTHER);
        area.setForeground(mine ? Color.WHITE : Color.BLACK);
        area.setBorder(new EmptyBorder(8, 12, 8, 12));
        JPanel bubble = new JPanel(new BorderLayout());
        bubble.setBackground(mine ? MINE : OTHER);
        bubble.add(area);
        addToChat(bubble, mine);
    }

    private void image(String sender, byte[] data, boolean mine) {
        ImageIcon icon = new ImageIcon(data);
        Image img = icon.getImage().getScaledInstance(280, -1, Image.SCALE_SMOOTH);
        JLabel label = new JLabel(new ImageIcon(img));
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel(sender, JLabel.CENTER));
        panel.add(label);
        addToChat(panel, mine);
    }

    private void file(String sender, String name, byte[] data, boolean mine) {
        JButton btn = new JButton(name + " (" + (data.length / 1024) + " KB)");
        btn.addActionListener(e -> {
            JFileChooser saver = new JFileChooser();
            saver.setSelectedFile(new File(name));
            if (saver.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
                try {
                    Files.write(saver.getSelectedFile().toPath(), data);
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(this, "Erreur");
                }
            }
        });
        JPanel panel = new JPanel(new FlowLayout(mine ? FlowLayout.RIGHT : FlowLayout.LEFT));
        panel.add(btn);
        addToChat(panel, mine);
    }

    private void system(String text) {
        JLabel lbl = new JLabel(text, JLabel.CENTER);
        lbl.setForeground(new Color(142, 142, 147));
        lbl.setFont(lbl.getFont().deriveFont(Font.ITALIC));
        addToChat(lbl, false);
    }

    private void addToChat(Component c, boolean mine) {
        JPanel wrapper = new JPanel(new FlowLayout(mine ? FlowLayout.RIGHT : FlowLayout.LEFT, 12, 4));
        wrapper.setOpaque(false);
        wrapper.add(c);
        SwingUtilities.invokeLater(() -> {
            chatPanel.add(wrapper);
            chatPanel.revalidate();
            JScrollBar bar = ((JScrollPane) chatPanel.getParent().getParent()).getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        });
    }

    private void updateUsers(String line) {
        SwingUtilities.invokeLater(() -> {
            userListModel.clear();  // ← Toujours vider d'abord
            String usersStr = line.substring(12).trim();
            if (!usersStr.isEmpty()) {
                for (String u : usersStr.split(",")) {
                    if (!u.isEmpty()) {
                        userListModel.addElement(u);
                    }
                }
            }
        });
    }
    private String getRecipient(String text) {
        if (text == null || !text.startsWith("@")) return null;
        int space = text.indexOf(' ');
        return space == -1 ? text.substring(1).trim() : text.substring(1, space).trim();
    }

    private void enableInput(boolean enable) {
        messageField.setEnabled(enable && connected);
        sendBtn.setEnabled(enable && connected);
        imageBtn.setEnabled(enable && connected);
        fileBtn.setEnabled(enable && connected);
        recordBtn.setEnabled(connected);
        connectBtn.setEnabled(!enable);
    }

    private void cleanup() {
        tempFiles.forEach(f -> { if (f.exists()) f.delete(); });
        tempFiles.clear();
    }

    private void disconnect() {
        if (recording) stopRecordingAndSend();
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
        connected = false;
        enableInput(false);
        system("Déconnecté");
        userListModel.clear();
        cleanup();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(ChatClientGUI::new);
    }
}