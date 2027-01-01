import type { LegalContentState } from "@/areas/operations/installation/site/lib/legal";

/** An invented notice of the length that a university or a company really publishes. */
const PRIVACY = `# Privacy notice of Orbit Labs

Last updated: 3 November 2026

Orbit Labs GmbH runs this Hephaestus server for its software teams. This notice explains which personal data the server processes, why, for how long, and [which rights you have](#7-your-rights). No [automated decision](#automated-decisions) is made about you.

## 1. Who is responsible

Orbit Labs GmbH  
Beispielstraße 12, 12345 Musterstadt, Germany  
Email: [privacy@orbit.example](mailto:privacy@orbit.example)

Our data protection officer answers questions about this notice: [dpo@orbit.example](mailto:dpo@orbit.example).

## 2. Which data we process

- **Sign-in:** the provider, your ID, your user name, your display name and the email address of each account that you connect.
- **Your work:** pull requests, issues, reviews, comments and commit metadata of the connected repositories.
- **Conversations:** what you write to Hephaestus and what it answers.
- **Checks and feedback:** what a practice review noted about your work, and your answers to it.
- **Security events:** sign-ins with IP address and browser.

We also process the work of people who contributed to a connected repository and never signed in here. We get this data from GitHub and GitLab.

## 3. Why we process it, and on which legal basis

We process your work to give you feedback on engineering practices and to answer your questions. The legal basis is our legitimate interest in the professional development of our teams under Art. 6(1)(f) GDPR. You can object to this at any time.

We process sign-ins and security events to keep the server secure. The legal basis is Art. 6(1)(f) GDPR.

### Automated decisions

Hephaestus makes no decision about you with legal or similar effects. Feedback is guidance. We do not use it to assess your performance.

## 4. Who receives your data

- Our hosting provider, Musterhost GmbH in Nuremberg, stores the database and the backups.
- The provider of the AI model receives the code, the discussion and the conversation that a review or an answer needs. It does not train models with them.
- Our mail provider delivers the notifications that you turn on.

## 5. Transfers outside the EU

The provider of the AI model can process data in the United States. It is certified under the EU–U.S. Data Privacy Framework. We have also agreed standard contractual clauses under Art. 46(2)(c) GDPR.

## 6. How long we keep it

| Data | Kept for |
| --- | --- |
| Your account and conversations | Until you delete your account |
| Work from connected repositories | While the repository is connected |
| Security events | 12 months |
| Backups | 30 days |

## 7. Your rights

You can ask us for access, correction, erasure, restriction and a copy of your data, and you can object to the processing. Write to [privacy@orbit.example](mailto:privacy@orbit.example). We answer within one month.

You can also complain to a supervisory authority, for example at the place where you live or work.

## 8. Cookies and browser storage

The server uses only the cookies and the browser storage that it needs for sign-in, security and your preferences. It uses no tracking.

## 9. Changes to this notice

We update this notice when the processing changes. The date at the top says when we last did.
`;

export const PUBLISHED_PRIVACY: LegalContentState = {
	status: "ready",
	content: { markdown: PRIVACY, source: "override" },
};

/** An invented imprint of the length that a German company publishes. */
const IMPRINT = `# Imprint

Information in accordance with § 5 DDG

## Publisher

Orbit Labs GmbH  
Beispielstraße 12  
12345 Musterstadt, Germany

## Contact

Phone: [+49 30 1234567](tel:+49301234567)  
Email: [hello@orbit.example](mailto:hello@orbit.example)

## Represented by

Erika Mustermann, managing director

## Register

Commercial register: Amtsgericht Musterstadt, HRB 123456  
VAT identification number: DE123456789

## Responsible for the content

Erika Mustermann, address as above
`;

export const PUBLISHED_IMPRINT: LegalContentState = {
	status: "ready",
	content: { markdown: IMPRINT, source: "override" },
};

/** An invented statement, with the sections that a public body in Germany needs. */
const ACCESSIBILITY = `_Last updated: 3 November 2026._

This statement covers the Hephaestus server of Orbit Labs. To report a barrier, write to [access@orbit.example](mailto:access@orbit.example).

## Compliance status

The app partly meets BITV 2.0, because of the barriers below.

## Known barriers

- **Forms.** Some forms do not say which field is missing.
- **Text from other sources.** Images in issues can have no text alternative.

## Enforcement procedure

If we do not answer within six weeks, you can ask the enforcement body for a review.
`;

export const PUBLISHED_ACCESSIBILITY: LegalContentState = {
	status: "ready",
	content: { markdown: ACCESSIBILITY, source: "override" },
};

export const NOT_PUBLISHED: LegalContentState = {
	status: "ready",
	content: { markdown: "", source: "disclaimer" },
};
