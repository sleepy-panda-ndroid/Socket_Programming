import java.io.File;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public class Server {
  public static final int PORT = 12345;
  public static final int MAX_BUFFER_SIZE = 1_000_000;
  public static final int MIN_CHUNK_SIZE = 512;
  public static final int MAX_CHUNK_SIZE = 2048;

  // the upload folder to store all the uploaded files by each user and their log
  // history
  // ........Need to update this if the location is changed....... \\
  public static final File logAndFileDirectory = new File("uploads");

  // shared across all the running threads. critical info.
  public static final AtomicLong currentBufferSize = new AtomicLong(0);
  public static final Map<String, Long> activeUploads = new ConcurrentHashMap<>(); // requestID to file size mapping

  public static final Set<String> allUsers = ConcurrentHashMap.newKeySet(); // all users ever to log in
  public static final Set<String> connectedClients = ConcurrentHashMap.newKeySet(); // only the users online

  // username to queue of unread messages
  public static final Map<String, Queue<String>> unreadMessages = new ConcurrentHashMap<>();

  // requestID to requester mapping. used to notify user when their request for
  // file is fulfilled
  public static final Map<String, String> requestOwner = new ConcurrentHashMap<>();

  // This will run 10 threads of the client handler so multiple users can log in
  // at the same time
  private static final ExecutorService clientPool = Executors.newFixedThreadPool(10);

  public static void main(String[] args) {
    retrieveUserInfo(); // this will retrieve the user names from the upload folder. spec does not
                        // require it. i am just putting it because it feels comfortable.
    System.out.println("Server is running...");
    // create upload directory
    if (!logAndFileDirectory.exists()) {
      logAndFileDirectory.mkdir();
    }
    try (ServerSocket serverSocket = new ServerSocket(PORT)) {
      while (true) {
        Socket socket = serverSocket.accept();
        clientPool.submit(new ClientHandler(socket));
      }
    } catch (Exception e) {
      System.out.println("Server error: " + e.getMessage());
    }
  }

  // HELPER FUNCTION
  // retrieve usernames from the upload folder when server restarts
  private static void retrieveUserInfo() {
    File[] users = logAndFileDirectory.listFiles(File::isDirectory);
    if (users == null)
      return;
    for (File userDir : users) {
      allUsers.add(userDir.getName());
      unreadMessages.putIfAbsent(userDir.getName(), new ArrayDeque<>());
    }
  }

  public static void sendMessage(String toUser, String message) {
    unreadMessages.putIfAbsent(toUser, new ConcurrentLinkedQueue<>());
    unreadMessages.get(toUser).add(message);
  }
}
