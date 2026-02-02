import java.io.*;
import java.net.*;
import java.util.*;

/**
 * CP372 Assignment 1 Server Side
 * Author: Kalen Hermalin
 * ID: 169048742
 * Usage: java Server <port> <width> <height> <note_width> <note_height>
 * <color_1> ... <color_n>
 */

public class Server {

	// Entry Point
	public static void main(String[] args) {
		// Not enough args were passed in to configure the server
		if (args.length < 6) {
			System.err.println(
					"java Server <port> <width> <height> <note_width> <note_height> <color_1> ... <color_n>");
			System.exit(1);
		}

		try {
			// Parse integer arguments
			int port = Integer.parseInt(args[0]);
			int board_width = Integer.parseInt(args[1]);
			int board_height = Integer.parseInt(args[2]);
			int note_width = Integer.parseInt(args[3]);
			int note_height = Integer.parseInt(args[4]);

			// Parse colors (strings) into list
			List<String> colors = new ArrayList<>();
			for (int i = 5; i < args.length; i++) {
				colors.add(args[i]);
			}

			Board board = new Board(board_width, board_height, note_width, note_height, colors);

			try (ServerSocket serverSocket = new ServerSocket(port)) {
				System.out.println("Server started on port: " + port);
				System.out.println("Board has size of: " + board_width + "x" + board_height
						+ ", Note Size: " + note_width + "x" + note_height);
				System.out.println("Allowed colors are: " + colors.toString());

				while (true) {
					Socket client = serverSocket.accept();
					System.out.println("New Client Connected: " + client.getInetAddress());

					new ClientHandler(client, board).start();
				}

			}
		} catch (NumberFormatException e) {
			System.err.println("Error: Port and dimensions must be integer values!");
			System.exit(1);

		} catch (IOException e) {
			System.err.println("Server Error: " + e.getMessage());
			System.exit(1);
		}
	}

	private static class ClientHandler extends Thread {
		private final Socket socket;
		private final Board board;
		private BufferedReader in;
		private PrintWriter out;

		public ClientHandler(Socket sock, Board board) {
			this.socket = sock;
			this.board = board;
		}

		@Override
		public void run() {
			try {
				this.in = new BufferedReader(
						new InputStreamReader(this.socket.getInputStream(), "UTF-8"));
				this.out = new PrintWriter(
						new OutputStreamWriter(this.socket.getOutputStream(), "UTF-8"), true);

				StringBuilder handshake = new StringBuilder();
				handshake.append(this.board.width).append(" ")
						.append(this.board.height).append(" ")
						.append(this.board.noteWidth).append(" ")
						.append(this.board.noteHeight).append(" ");

				for (String color : board.validColors) {
					handshake.append(" ").append(color);
				}
				this.out.println(handshake.toString());

				String line;
				while ((line = this.in.readLine()) != null) {

					if (line.trim().isEmpty())
						continue;

					String response = processCommand(line.trim());

					if (response != null)
						this.out.println(response);
					if (line.trim().equals("DISCONNECT"))
						break;
				}

			} catch (IOException e) {
				System.out.println("Client disconnected abruptly: " + e.getMessage());
			} finally {
				try {
					this.socket.close();
				} catch (IOException e) {
					System.out.println("Error closing socket: " + e.getMessage());
				}
			}

		}

		private String processCommand(String commandString) {
			
			String[] parts = commandString.split(" ");
			String command = parts[0];
			try {
				switch (command) {
					case "POST":
					if (parts.length < 5) return "ERROR INVALID_FORMAT";
					int x = Integer.parseInt(parts[1]);
					int y = Integer.parseInt(parts[2]);
					String color = parts[3];
					int msgStartIndex = commandString.indexOf(color) + color.length() + 1;
					if (msgStartIndex >= commandString.length()) return "ERROR INVALID_FORMAT";
					String message = commandString.substring(msgStartIndex);
					return board.postNote(x, y, color, message);

					case "GET":
					if (parts.length == 2 && parts[1].equals("PINS")) {
						return board.GetPins();
					}
					return board.getNotes(commandString);

					case "PIN":
					if (parts.length != 3) return "ERROR INVALID_FORMAT";

					return board.pin(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
					
					case "UNPIN":

					if (parts.length != 3) return "ERROR INVALID_FORMAT";

					return board.unpin(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
					
					case "CLEAR":
					return board.clear();

					case "SHAKE":
					return board.shake();
					
					case "DISCONNECT":
						return "OK";
					default:
						return "ERROR INVALID_FORMAT";
				}

			} catch (NumberFormatException e) {
				return "ERROR INVALID_FORMAT";
			} catch (Exception e) {
				e.printStackTrace();
				return "ERROR INVALID_FORMAT";
			}

		}

	}

	private static class Board {
		final int width;
		final int height;
		final int noteWidth;
		final int noteHeight;
		final List<String> validColors;

		// State to hold notes and pins
		private final List<Note> notes = new ArrayList<>();
		private final List<Pin> pins = new ArrayList<>();

		public Board(int w, int h, int nw, int nh, List<String> colors) {

			this.width = w;
			this.height = h;
			this.noteWidth = nw;
			this.noteHeight = nh;
			this.validColors = colors;
		}

		public synchronized String postNote(int x, int y, String color, String message) {
			if (x < 0 || y < 0)
				return "ERROR OUT_OF_BOUNDS";
			if (!validColors.contains(color))
				return "ERROR COLOR_NOT_SUPPORTED";

			if (x + this.noteWidth > this.width || y + this.noteHeight > this.height)
				return "ERROR OUT_OF_BOUNDS";

			Note newNote = new Note(x, y, noteWidth, noteHeight, color, message);
			for (Note n : this.notes) {
				if (isCompleteOverlap(newNote, n))
					return "ERROR COMPLETE_OVERLAP";
			}
			notes.add(newNote);
			return "OK";

		}

		public synchronized String GetPins() {
			StringBuilder sb = new StringBuilder();
			sb.append("PIN_COUNT ").append(this.pins.size());
			for (Pin p : this.pins) {
				sb.append("\n").append(p.x).append(" ").append(p.y);
			}
			return sb.toString();

		}

		public synchronized String getNotes(String command) {
			String colorF = null;
			Integer containsX = null;
			Integer containsY = null;
			String refersToF = null;

			String[] tokens = command.split(" ");
			for (int i = 1; i < tokens.length; i++) {

				if (tokens[i].startsWith("color=")) {
					colorF = tokens[i].substring(6);
				} else if (tokens[i].startsWith("contains=")) {
					try {
						String x = tokens[i].substring(9);
						containsX = Integer.parseInt(x);
						containsY = Integer.parseInt(tokens[++i]);
					} catch (NumberFormatException e) {
						System.out.println("Error: " + e.toString());
						return "ERROR INVALID_FORMAT";
					}
				} else if (tokens[i].startsWith("refersTo=")) {
					refersToF = tokens[i].substring(9);
				}
			}
			List<Note> results = new ArrayList<>();

			for (Note n : this.notes) {
				boolean isMatch = true;

				if (colorF != null && !n.color.equals(colorF))
					isMatch = false;
				if (containsX != null && containsY != null) {
					if (!n.contains(containsX, containsY))
						isMatch = false;
				}
				if (refersToF != null && !n.message.contains(refersToF))
					isMatch = false;

				if (isMatch)
					results.add(n);
			}
			StringBuilder sb = new StringBuilder();
			sb.append("FOUND ").append(results.size());
			for (Note n : results) {
				sb.append("\n").append(n.x).append(" ")
						.append(n.y).append(" ")
						.append(n.width).append(" ")
						.append(n.height).append(" ")
						.append(n.color).append(" ")
						.append(n.message);
			}
			return sb.toString();
		}

		public synchronized String pin(int x, int y) {
			if (x < 0 || y < 0 || x > this.width || y > this.height)
				return "ERROR OUT_OF_BOUNDS";

			boolean noteFound = false;
			for (Note n : this.notes) {
				if (n.contains(x, y)) {
					n.pinCount++;
					noteFound = true;
				}
			}
			if (!noteFound)
				return "ERROR NOTE_NOT_FOUND";

			this.pins.add(new Pin(x, y));
			return "OK";

		}

		public synchronized String unpin(int x, int y) {

			if (x < 0 || y < 0 || x > this.width || y > this.height)
				return "ERROR OUT_OF_BOUNDS";
			boolean pinFound = false;

			Iterator<Pin> pinIter = this.pins.iterator();
			while (pinIter.hasNext()) {
				Pin p = pinIter.next();
				if (p.x == x && p.y == y) {
					pinIter.remove();
					pinFound = true;
					break;
				}
			}
			if (!pinFound)
				return "ERROR PIN_NOT_FOUND";
			for (Note n : this.notes) {
				if (n.contains(x, y)) {
					if (n.pinCount > 0)
						n.pinCount--;
				}
			}
			return "OK";

		}

		public synchronized String shake() {
			this.notes.removeIf(n -> n.pinCount == 0);
			return "OK";
		}

		public synchronized String clear() {
			this.notes.clear();
			this.pins.clear();
			return "OK";
		}

		private boolean isCompleteOverlap(Note newNote, Note old) {
			return newNote.x == old.x && newNote.y == old.y && newNote.width == old.width
					&& newNote.height == old.height;
		}
	}

	private static class Note {
		int width;
		int height;
		int x;
		int y;
		String color;
		String message;
		int pinCount = 0;

		public Note(int x, int y, int nw, int nh, String color, String message) {
			this.x = x;
			this.y = y;
			this.height = nh;
			this.width = nw;
			this.message = message;
			this.color = color;

		}

		public boolean contains(int x, int y) {
			return x >= this.x && x < this.x + this.width && y >= this.y && y < this.y + this.height;
		}

	}

	private static class Pin {

		int x;
		int y;

		public Pin(int x, int y) {
			this.x = x;
			this.y = y;
		}

	}
}
