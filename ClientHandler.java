import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public class ClientHandler extends Thread {
  private final Socket clientSocket;
  private DataInputStream in;
  private DataOutputStream out;

  private String username;
  private File userDirectory;

  public ClientHandler(Socket socket) {
    this.clientSocket = socket;
  }

  @Override
  public void run() {
    boolean loggedIn = false;
    try {
      in = new DataInputStream(clientSocket.getInputStream());
      out = new DataOutputStream(clientSocket.getOutputStream());

      if (authenticateClient()) {
        loggedIn = true;
        handleClientRequests();
      }
    } catch (Exception e) {
      // client disconnected or error
    } finally {
      if (loggedIn) {
        Server.connectedClients.remove(username);
      }
      try {
        clientSocket.close();
      } catch (IOException ignored) {
        //
      }
    }
  }

  private boolean authenticateClient() throws IOException {
    username = in.readUTF();
    if (Server.connectedClients.contains(username)) {
      out.writeUTF("Username already in use. Connection closed.");
      clientSocket.close();
      return false;
    }

    out.writeUTF("Welcome, " + username + "! Connection established.");

    Server.connectedClients.add(username);
    Server.allUsers.add(username);
    Server.unreadMessages.putIfAbsent(username, new ArrayDeque<>());

    userDirectory = new File(Server.logAndFileDirectory, username);
    userDirectory.mkdir();
    return true;
  }

  private void handleClientRequests() throws IOException {
    while (true) {
      String command = in.readUTF();
      switch (command) {
        case "listUsers":
          listUsers();
          break;
        case "listOwnFiles":
          listOwnFiles();
          break;
        case "listPublicFiles":
          listPublicFiles();
          break;
        case "uploadFile":
          uploadFile();
          break;
        case "downloadFile":
          downloadFile();
          break;
        case "requestFile":
          requestFile();
          break;
        case "showUnreadMessages":
          showUnreadMessages();
          break;
        case "showLogHistory":
          showLogHistory();
          break;
        case "logout":
          logout();
          return;
      }
    }
  }

  private void listUsers() throws IOException {
    String userList = "";
    for (String user : Server.allUsers) {
      userList += user;
      if (Server.connectedClients.contains(user))
        userList += " [online]\n";
      else
        userList += " [offline]\n";
    }
    if (userList.isBlank())
      out.writeUTF("No user found.");
    else
      out.writeUTF(userList);
  }

  private void listOwnFiles() throws IOException {
    StringBuilder sb = new StringBuilder("Your files:\n");
    listDir(sb, new File(userDirectory, "public"), "[PUBLIC]");
    listDir(sb, new File(userDirectory, "private"), "[PRIVATE]");
    out.writeUTF(sb.toString());
  }

  private void listPublicFiles() throws IOException {
    StringBuilder sb = new StringBuilder("Public files:\n");
    for (String user : Server.allUsers) {
      if (user.equals(username))
        continue;
      File pub = new File(Server.logAndFileDirectory, user + "/public");
      if (pub.exists()) {
        listDir(sb, pub, user);
      }
    }
    out.writeUTF(sb.toString());
  }

  private void uploadFile() throws IOException {
    String fileName = in.readUTF();
    long fileSize = in.readLong();
    String requestID = in.readUTF();

    File destinationFolder;
    if (requestID.equalsIgnoreCase("none") || requestID.isBlank()) {
      String accessType = in.readUTF();
      destinationFolder = new File(userDirectory, accessType.toLowerCase());
    } else {
      destinationFolder = new File(userDirectory, "public");
    }
    destinationFolder.mkdirs();

    // BUFFER CHECK (spec compliant)
    if (Server.currentBufferSize.get() + fileSize > Server.MAX_BUFFER_SIZE) {
      out.writeUTF("ERROR");
      return;
    }

    int chunkSize = new Random().nextInt(
        Server.MAX_CHUNK_SIZE - Server.MIN_CHUNK_SIZE + 1) + Server.MIN_CHUNK_SIZE;

    String fileID = UUID.randomUUID().toString();
    Server.activeUploads.put(fileID, fileSize);
    Server.currentBufferSize.addAndGet(fileSize);

    out.writeUTF("OK");
    out.writeInt(chunkSize);
    out.writeUTF(fileID);

    File file = new File(destinationFolder, fileName);

    long received = 0;
    try (FileOutputStream fos = new FileOutputStream(file)) {
      while (received < fileSize) {
        int toRead = (int) Math.min(chunkSize, fileSize - received);
        byte[] buffer = new byte[toRead];
        in.readFully(buffer);
        fos.write(buffer);
        received += toRead;
        out.writeUTF("ACK");
      }

      String completion = in.readUTF();
      if (!completion.equals("COMPLETE") || received != fileSize) {
        logHistory(fileName, "UPLOAD", "INCOMPLETE");
        throw new IOException("Upload incomplete");
      }

      out.writeUTF("SUCCESS");
      logHistory(fileName, "UPLOAD", "SUCCESS");
    } catch (Exception e) {
      file.delete();
      out.writeUTF("FAILED");
      logHistory(fileName, "UPLOAD", "Failed");
    } finally {
      Server.activeUploads.remove(fileID);
      Server.currentBufferSize.addAndGet(-fileSize);
    }

    if (!requestID.equalsIgnoreCase("none") && !requestID.isBlank()) {
      forwardMessageToClients(requestID);
    }

  }

  private void requestFile() throws IOException {
    String description = in.readUTF();
    String recipient = in.readUTF();

    String requestId = UUID.randomUUID().toString();
    Server.requestOwner.put(requestId, username);

    String msg = "File request [" + requestId + "]: " +
        description + " from " + username;

    if (recipient.equalsIgnoreCase("ALL")) {
      for (String user : Server.allUsers) {
        if (!user.equals(username))
          Server.sendMessage(user, msg);
      }
    } else {
      Server.sendMessage(recipient, msg);
    }

    out.writeUTF("Request sent. Request ID: " + requestId);
  }

  // Handle file download request from the client
  private void downloadFile() throws IOException {
    String owner = in.readUTF();
    String fileName = in.readUTF();

    File file;
    // downloading own files
    if (owner.equals(username)) {
      file = new File(Server.logAndFileDirectory, owner + "/public/" + fileName); // look for public files
      if (!file.exists())
        file = new File(Server.logAndFileDirectory, owner + "/private/" + fileName); // if not found look for private
                                                                                     // files
    }
    // downloading other files
    else {
      file = new File(Server.logAndFileDirectory, owner + "/public/" + fileName); // can look only on the public files
    }
    if (!file.exists()) {
      logHistory(fileName, "DOWNLOAD", "FAILED");
      out.writeUTF("ERROR");
      return;
    }
    out.writeUTF("OK");

    out.writeLong(file.length());
    int chunkSize = Server.MAX_CHUNK_SIZE;
    out.writeInt(chunkSize);

    try (FileInputStream fis = new FileInputStream(file)) {
      byte[] buffer = new byte[chunkSize];
      int bytesRead;
      while ((bytesRead = fis.read(buffer)) != -1) {
        out.write(buffer, 0, bytesRead);
      }
    } catch (Exception e) {
      logHistory(fileName, "DOWNLOAD", "FAILED");
      return;
    }
    logHistory(fileName, "DOWNLOAD", "COMPLETE");
  }

  private void showUnreadMessages() throws IOException {
    Queue<String> q = Server.unreadMessages.get(username);
    if (q == null || q.isEmpty()) {
      out.writeUTF("No unread messages.");
      return;
    }
    StringBuilder sb = new StringBuilder();
    while (!q.isEmpty()) {
      sb.append(q.poll()).append("\n"); // retrieve and remove
    }
    out.writeUTF(sb.toString());
  }

  private void showLogHistory() {
    File logFile = new File(userDirectory, "history.log");
    try {
      String content = Files.readString(logFile.toPath(), StandardCharsets.UTF_8);
      out.writeUTF(content);
    } catch (Exception e) {
      try {
        out.writeUTF("Log history not found");
      } catch (IOException e1) {
        e1.printStackTrace();
      }
    }
  }

  private void logout() throws IOException {
    Server.connectedClients.remove(username);
    out.writeUTF("You have been logged out.");
    clientSocket.close();
  }

  private void listDir(StringBuilder sb, File dir, String tag) {
    if (!dir.exists())
      return;
    for (File f : Objects.requireNonNull(dir.listFiles())) {
      sb.append(tag).append(" ").append(f.getName()).append("\n");
    }
  }

  // let user know that their file has been uploaded
  private void forwardMessageToClients(String requestID) {
    String requester = Server.requestOwner.get(requestID);

    if (requester == null)
      return;

    String msg = "Your requested file (Request ID: " +
        requestID + ") has been uploaded by " + username;

    Server.sendMessage(requester, msg);
  }

  private void logHistory(String fileName, String action, String status) {
    File logFile = new File(userDirectory, "history.log");
    String time = java.time.LocalDateTime.now().toString();
    String entry = time + " | " + action + " | " + fileName + " | " + status + "\n";

    try (FileWriter fw = new FileWriter(logFile, true)) {
      fw.write(entry);
    } catch (IOException e) {
      e.printStackTrace();
    }
  }
}
