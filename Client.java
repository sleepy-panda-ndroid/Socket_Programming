
import java.io.*;
import java.net.*;

public class Client {

  // Constants
  private static final String SERVER_ADDRESS = "localhost"; // Server address (localhost for local connection)
  private static final int SERVER_PORT = 12345; // Server port

  private static DataInputStream in;
  private static DataOutputStream out;
  private static String username;

  public static void main(String[] args) {
    try (Socket socket = new Socket(SERVER_ADDRESS, SERVER_PORT)) {
      // Set up input and output streams for communication
      in = new DataInputStream(socket.getInputStream());
      out = new DataOutputStream(socket.getOutputStream());

      // Authenticate and handle client operations
      authenticate();
      handleClientRequests();
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  // Authenticate the client with the server
  private static void authenticate() throws IOException {
    // Get username from the user
    System.out.print("enter user name: ");
    BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
    username = reader.readLine();

    // Send username to the server for authentication
    out.writeUTF(username);
    String response = in.readUTF();
    System.out.println(response);

    // If the server rejects, exit
    if (response.contains("closed")) {
      System.exit(0);
    }
  }

  // Handle client commands like upload, download, etc.
  private static void handleClientRequests() throws IOException {
    while (true) {
      // show list of available commands
      System.out.println("\nAvailable Commands:\n" +
          "1. listOwnFiles\n" +
          "2. listOthersFiles\n" +
          "3. Upload file\n" +
          "4. Download file\n" +
          "5. Request file\n" +
          "6. listUser\n" +
          "7. showunreadMessage\n" +
          "8. showLogHistory\n" +
          "9. Logout\n");
      System.out.print("Enter your command: ");

      BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
      String command = reader.readLine();
      switch (command) {
        case "1":
          listOwnFiles();
          break;
        case "2":
          listPublicFiles();
          break;
        case "3":
          uploadFile();
          break;
        case "4":
          downloadFile();
          break;
        case "5":
          requestFile();
          break;
        case "6":
          listUsers();
          break;
        case "7":
          showUnreadMessages();
          break;
        case "8":
          showLogHistory();
          break;
        case "9":
          logout();
          return;
        default:
          System.out.println("Invalid command.");
      }
    }
  }

  // List all files uploaded by the client
  private static void listOwnFiles() throws IOException {
    out.writeUTF("listOwnFiles");
    System.out.println(in.readUTF());
  }

  private static void listPublicFiles() throws IOException {
    out.writeUTF("listPublicFiles");
    System.out.println(in.readUTF());
  }

  // get the file path from the user
  private static File getFilePath() throws IOException {
    System.out.print("Enter the full path of the file to upload: ");
    BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
    String fileName = reader.readLine();

    File file = new File(fileName);
    if (!file.exists()) {
      System.out.println("File not found.");
      return null;
    }
    return file;
  }

  private static void uploadFile() throws IOException {
    File file = getFilePath();
    if (file == null)
      return;

    out.writeUTF("uploadFile");
    out.writeUTF(file.getName());
    out.writeLong(file.length());

    BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
    System.out.print("enter request id: ");
    String requestID = reader.readLine();
    out.writeUTF(requestID);

    if (requestID.equalsIgnoreCase("none") || requestID.isBlank()) {
      System.out.print("enter access type (public/private): ");
      out.writeUTF(reader.readLine());
    }

    String status = in.readUTF();
    if (!status.equals("OK")) {
      System.out.println("Upload rejected (buffer full)");
      return;
    }

    int chunkSize = in.readInt();
    String fileID = in.readUTF();

    try (FileInputStream fis = new FileInputStream(file)) {
      byte[] buffer = new byte[chunkSize];
      int bytesRead;
      while ((bytesRead = fis.read(buffer)) != -1) {
        out.write(buffer, 0, bytesRead);
        String ack = in.readUTF();
        if (!ack.equals("ACK")) {
          System.out.println("Upload failed");
          return;
        }
      }
      out.writeUTF("COMPLETE");
      out.flush();
      System.out.println(in.readUTF());

    }
  }

  // Download a file from the server
  private static void downloadFile() throws IOException {
    out.writeUTF("downloadFile");

    BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
    System.out.print("Enter the name of owner: ");
    String owner = reader.readLine();
    System.out.print("Enter the file name to download: ");
    String fileName = reader.readLine();

    out.writeUTF(owner);
    out.writeUTF(fileName);

    String status = in.readUTF(); // status OK: file found, error: not found
    if (!status.equalsIgnoreCase("OK")) {
      System.out.println("File not found.");
      return;
    }

    // Receive the file size and chunk size from the server
    long fileSize = in.readLong();
    int chunkSize = in.readInt();

    System.out.print("Enter destination path: ");
    String destFolder = reader.readLine();
    File destFolderFile = new File(destFolder);

    // Ensure the destination folder exists
    if (!destFolderFile.exists()) {
      destFolderFile.mkdirs(); // Create directories if not present
    }

    File destFile = new File(destFolder, fileName); // create a file in the destFolder with the same name

    long received = 0;
    try (FileOutputStream fos = new FileOutputStream(destFile)) {
      byte[] buffer = new byte[chunkSize];
      while (received < fileSize) {
        int toRead = (int) Math.min(chunkSize, fileSize - received);
        in.readFully(buffer, 0, toRead); // Read chunk data from the server
        fos.write(buffer, 0, toRead); // Write chunk to file
        received += toRead;
      }
    } catch (Exception e) {
      System.out.println("Download Failed: " + e.getMessage());
      return;
    }

    // After the download, check if the total received matches the file size
    if (received == fileSize) {
      System.out.println("Download Complete");
    } else {
      System.out.println("Download Incomplete. Received " + received + " out of " + fileSize + " bytes.");
    }
  }

  // Request a file from another client
  private static void requestFile() throws IOException {
    out.writeUTF("requestFile");

    System.out.print("Enter file description: ");
    BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
    String description = reader.readLine();

    System.out.print("Enter recipient username: ");
    String recipient = reader.readLine();

    out.writeUTF(description); // Send description
    out.writeUTF(recipient); // Send recipient username

    String response = in.readUTF();
    System.out.println(response);
  }

  // Logout the client and close the connection
  private static void logout() throws IOException {
    out.writeUTF("logout"); // Command to logout
    System.out.println("You have been logged out.");
  }

  //
  private static void listUsers() throws IOException {
    out.writeUTF("listUsers");
    String response = in.readUTF();
    System.out.println(response);
  }

  private static void showUnreadMessages() throws IOException {
    out.writeUTF("showUnreadMessages");
    String response = in.readUTF();
    System.out.println(response);
  }

  private static void showLogHistory() throws IOException {
    out.writeUTF("showLogHistory");
    String response = in.readUTF();
    System.out.println(response);
  }
}
