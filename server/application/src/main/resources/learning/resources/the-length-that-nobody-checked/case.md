---
name: The length that nobody checked
summary: Heartbleed let strangers read parts of the memory of servers. The cause was one missing check at the entrance.
---

## What happened

Two computers with an encrypted connection can ask each other: “Are you still there?”
The message carries some data, and a number that says how many bytes it is.
The other side sends the same data back.

Some versions of OpenSSL, a library for such connections, believed the number.
Someone could send one byte and claim that it was 64,000.
The answer then held other bytes from the memory too, which had nothing to do with the message.

OpenSSL released the repair on April 7, 2014.

## Stop and think

- Two values came in, and each looked fine alone. What should have been compared?
- Which message would a test have to send to find this?
- Where does your program believe a number that someone else sends?

## What you can take from it

Check values against each other, and not only one by one.
Does the end come after the start? Does the total match the items?

The rule was there.
The standard says that a message with a number that’s too large must be thrown away.
When you follow a standard, look for what it says about invalid messages. How would a test show that your program does that?

## Read more

- [OpenSSL security advisory](https://openssl-library.org/news/secadv/20140407.txt), OpenSSL, 2014. The whole problem in one sentence.
- [RFC 6520, section 4](https://www.rfc-editor.org/rfc/rfc6520.html#section-4), 2012. The standard, with the rule about the length.
