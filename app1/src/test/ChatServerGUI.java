package test;

import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.net.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;

public class ChatServerGUI extends JFrame {
    private static final int PORT = 5005;
    private JTextArea logArea;
    private DefaultListModel<String> userModel = new DefaultListModel<>();
    private JButton startBtn = new JButton("Démarrer");
    private JButton stopBtn = new JButton("Arrêter");
    private ServerThread server;
    private final DateTimeFormatter dtf = DateTimeFormatter.ofPattern("HH:mm");

    public ChatServerGUI() {
        setTitle("Serveur Chat");
        setSize(700, 400);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout());

        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Consolas", Font.PLAIN, 12));
        add(new JScrollPane(logArea), BorderLayout.CENTER);

        JList<String> users = new JList<>(userModel);
        JScrollPane userPane = new JScrollPane(users);
        userPane.setBorder(BorderFactory.createTitledBorder("Connectés"));
        userPane.setPreferredSize(new Dimension(160, 0));
        add(userPane, BorderLayout.EAST);

        JPanel btns = new JPanel();
        stopBtn.setEnabled(false);
        btns.add(startBtn); btns.add(stopBtn);
        add(btns, BorderLayout.SOUTH);

        startBtn.addActionListener(e -> start());
        stopBtn.addActionListener(e -> stop());

        setLocationRelativeTo(null);
        setVisible(true);
    }

    private void start() {
        server = new ServerThread();
        new Thread(server).start();
        startBtn.setEnabled(false);
        stopBtn.setEnabled(true);
    }

    private void stop() {
        if (server != null) server.stop();
        startBtn.setEnabled(true);
        stopBtn.setEnabled(false);
    }

    private void log(String msg) {
        String t = "[" + LocalDateTime.now().format(dtf) + "] " + msg + "\n";
        SwingUtilities.invokeLater(() -> {
            logArea.append(t);
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
        try (PrintWriter pw = new PrintWriter(new FileWriter("chat_history.log", true))) {
            pw.println(t.trim());
        } catch (IOException ignored) {}
    }

    private void updateUsers() {
        SwingUtilities.invokeLater(() -> {
            userModel.clear();
            server.clients.keySet().forEach(userModel::addElement);
        });
    }
    
    private class ServerThread implements Runnable {
        private ServerSocket sock;
        private ExecutorService pool = Executors.newCachedThreadPool();
        private Map<String, ClientHandler> clients = new ConcurrentHashMap<>();
        private volatile boolean running = true;

        @Override
        public void run() {
            try {
                sock = new ServerSocket(PORT);
                log("Serveur démarré sur port " + PORT);
                while (running) {
                    pool.execute(new ClientHandler(sock.accept()));
                }
            } catch (IOException e) {
                if (running) log("Erreur : " + e.getMessage());
            }
        }

        void stop() {
            running = false;
            try { if (sock != null) sock.close(); } catch (IOException ignored) {}
            clients.values().forEach(ClientHandler::close);
            pool.shutdownNow();
            clients.clear();
            updateUsers();
            log("Serveur arrêté.");
        }

        void broadcast(String msg, ClientHandler from) {
            log(msg);
            clients.values().stream()
                   .filter(c -> c != from)
                   .forEach(c -> c.send(msg));
        }

        void sendUserList() {
            // Capture une copie immuable de la liste
            List<String> currentUsers = new ArrayList<>(clients.keySet());
            String listMsg = "USERS_UPDATE " + String.join(",", currentUsers);

            // Envoie à TOUS les clients (y compris le nouveau)
            clients.values().forEach(c -> c.send(listMsg));

            // Met à jour le GUI du serveur
            updateUsers();
        }
        void remove(String name) {
            clients.remove(name);
            broadcast(name + " a quitté.", null);
            sendUserList();
        }

        private class ClientHandler implements Runnable {
            private Socket s;
            private PrintWriter out;
            private String name;

            ClientHandler(Socket s) { this.s = s; }

            @Override
            public void run() {
                try {
                    out = new PrintWriter(s.getOutputStream(), true);
                    name = new BufferedReader(new InputStreamReader(s.getInputStream())).readLine();

                    if (name == null || name.isEmpty() || clients.containsKey(name)) {
                        out.println("Nom invalide.");
                        s.close();
                        return;
                    }

                    clients.put(name, this);
                    log(name + " connecté.");
                    broadcast(name + " a rejoint.", this);

                    // ENVOIE LA LISTE À TOUS APRÈS AJOUT
                    sendUserList();  // ← UN SEUL APPEL, À TOUS

                    String msg;
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
                    while ((msg = in.readLine()) != null) {
                        if (msg.startsWith("IMAGE:")) {
                            broadcast("IMG_FROM:" + name + ":" + msg.substring(6), this);
                        }
                        else if (msg.startsWith("PRIVATE_IMAGE:")) {
                            String[] p = msg.split(":", 3);
                            if (p.length == 3) {
                                ClientHandler t = clients.get(p[1]);
                                if (t != null) {
                                    t.send("IMG_FROM:" + name + " (privé) :" + p[2]);
                                    send("IMG_FROM:" + name + " (privé → " + p[1] + ") :" + p[2]);
                                    log("[PRIVÉ] Image " + name + " → " + p[1]);
                                } else send(p[1] + " hors ligne.");
                            }
                        }
                        else if (msg.startsWith("AUDIO:")) {
                            broadcast("AUDIO_FROM:" + name + ":" + msg.substring(6), this);
                        }
                        else if (msg.startsWith("PRIVATE_AUDIO:")) {
                            String[] p = msg.split(":", 3);
                            if (p.length == 3) {
                                ClientHandler t = clients.get(p[1]);
                                if (t != null) {
                                    t.send("AUDIO_FROM:" + name + " (privé) :" + p[2]);
                                    send("AUDIO_FROM:" + name + " (privé → " + p[1] + ") :" + p[2]);
                                    log("[PRIVÉ] Audio " + name + " → " + p[1]);
                                } else send(p[1] + " hors ligne.");
                            }
                        }
                        else if (msg.startsWith("FILE:")) {
                            String[] p = msg.split(":", 3);
                            if (p.length == 3) {
                                broadcast("FILE_FROM:" + name + ":" + p[1] + ":" + p[2], this);
                            }
                        }
                        else if (msg.startsWith("PRIVATE_FILE:")) {
                            String[] p = msg.split(":", 4);
                            if (p.length == 4) {
                                ClientHandler t = clients.get(p[1]);
                                if (t != null) {
                                    t.send("FILE_FROM:" + name + " (privé):" + p[2] + ":" + p[3]);
                                    send("FILE_FROM:" + name + " (privé → " + p[1] + "):" + p[2] + ":" + p[3]);
                                    log("[PRIVÉ] Fichier " + name + " → " + p[1]);
                                } else {
                                    send(p[1] + " hors ligne.");
                                }
                            }
                        }
                        else if (msg.startsWith("@")) {
                            int sp = msg.indexOf(' ');
                            if (sp > 1) {
                                String to = msg.substring(1, sp);
                                String txt = msg.substring(sp + 1);
                                ClientHandler t = clients.get(to);
                                if (t != null) {
                                    t.send("[Privé de " + name + "] " + txt);
                                    send("[Privé → " + to + "] " + txt);
                                    log("[PRIVÉ] " + name + " → " + to + " : " + txt);
                                } else send(to + " hors ligne.");
                            }
                        }
                        else if (!msg.startsWith("TYPING:")) {
                            broadcast(name + " : " + msg, this);
                        }
                    }
                } catch (IOException e) {
                    log(name + " déconnecté.");
                } finally {
                    if (name != null) remove(name);
                    close();
                }
            }

            void send(String msg) { if (out != null) out.println(msg); }
            void close() { try { s.close(); } catch (IOException ignored) {} }
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(ChatServerGUI::new);
    }
}