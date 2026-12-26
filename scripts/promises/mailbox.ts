/** The mail server of the suite. It takes every email and asks for no password. */
import { once } from "node:events";
import { createServer, type Socket } from "node:net";
import { createInterface } from "node:readline";

/** The server of the suite reads the port from the same variable. */
const PORT = Number(process.env.SPRING_MAIL_PORT ?? 8098);

/** One connection (RFC 5321): the commands up to `DATA`, then the lines of the email up to a single dot. */
function serve(socket: Socket, take: (address: string, email: string) => void): void {
	const say = (line: string) => socket.write(`${line}\r\n`);
	let addresses: string[] = [];
	let email: string[] | undefined;
	// A client may leave without a word.
	socket.on("error", () => {
		socket.destroy();
	});
	createInterface({ input: socket }).on("line", (line) => {
		if (email !== undefined) {
			if (line !== ".") {
				email.push(line);
				return;
			}
			for (const address of addresses) {
				take(address, email.join("\n"));
			}
			[addresses, email] = [[], undefined];
			say("250 taken");
			return;
		}
		const recipient = /^RCPT TO:<(?<address>[^>]+)>/iu.exec(line)?.groups?.address;
		if (recipient !== undefined) {
			addresses.push(recipient);
		}
		if (/^DATA$/iu.test(line)) {
			email = [];
			say("354 go on");
		} else if (/^QUIT$/iu.test(line)) {
			say("221 goodbye");
			socket.end();
		} else {
			say("250 mailbox");
		}
	});
	say("220 mailbox");
}

/** Starts the mail server and returns how to stop it. `take` gets each email once for each of its addresses. */
export async function startMailbox(
	hostname: string,
	take: (address: string, email: string) => void,
): Promise<() => void> {
	const sockets = new Set<Socket>();
	const server = createServer((socket) => {
		sockets.add(socket);
		socket.once("close", () => {
			sockets.delete(socket);
		});
		serve(socket, take);
	});
	server.listen(PORT, hostname);
	await once(server, "listening");
	return () => {
		server.close();
		for (const socket of sockets) {
			socket.destroy();
		}
	};
}
