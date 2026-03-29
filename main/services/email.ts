import imaps from "imap-simple";
import { simpleParser } from "mailparser";
import nodemailer from "nodemailer";
import POP3Client from "poplib";

export interface EmailConfig {
    email: string;
    password?: string;
    host: string;
    port?: number;
    tls?: boolean;
    accessToken?: string;
    imapHost?: string;
    imapPort?: number;
    imapTls?: boolean;
    smtpHost?: string;
    smtpPort?: number;
    smtpSecure?: boolean;
    popHost?: string;
    popPort?: number;
    popTls?: boolean;
    receiveProtocol?: 'imap' | 'pop';
}

export interface FetchOptions {
    folder?: string;
    lastUid?: number;
    limit?: number;
    batchSize?: number;
    silentErrors?: boolean;
}

export interface FetchResult {
    emails: any[];
    totalCount: number;
    lastUid: number;
    hasMore: boolean;
}

export class EmailService {
    private config: EmailConfig | null = null;

    constructor() { }

    private normalizeFolderName(folder: string) {
        const normalized = String(folder || "INBOX").toLowerCase().trim();
        if (normalized === "inbox") return "inbox";
        if (normalized.includes("sent")) return "sent";
        if (normalized.includes("draft")) return "drafts";
        if (normalized.includes("trash")) return "trash";
        if (normalized.includes("spam")) return "spam";
        if (normalized.includes("junk")) return "junk";
        if (normalized.includes("archive") || normalized.includes("all mail")) return "archive";
        return normalized;
    }

    private createImapConfig(config: EmailConfig) {
        const imapHost = config.imapHost || config.host;
        const imapPort = config.imapPort || config.port || 993;
        const imapTls = config.imapTls ?? config.tls ?? true;
        const imapConfig: any = {
            imap: {
                user: config.email,
                host: imapHost,
                port: imapPort,
                tls: imapTls !== false,
                tlsOptions: { rejectUnauthorized: false }, // Bypass self-signed cert errors
                authTimeout: 30000,
                connTimeout: 30000,
            },
        };

        if (config.accessToken) {
            // Correctly format SASL XOAUTH2 string: user={user}\x01auth=Bearer {token}\x01\x01
            const authData = `user=${config.email}\x01auth=Bearer ${config.accessToken}\x01\x01`;
            imapConfig.imap.xoauth2 = Buffer.from(authData).toString("base64");
        } else {
            imapConfig.imap.password = config.password;
        }

        return imapConfig;
    }

    async connectAndFetch(config: EmailConfig, options: FetchOptions = {}): Promise<FetchResult> {
        const imapConfig = this.createImapConfig(config);
        const folder = options.folder || "INBOX";
        const localFolder = this.normalizeFolderName(folder);
        const batchSize = options.batchSize || 50;

        try {
            const connection = await imaps.connect(imapConfig);
            await connection.openBox(folder);

            // Get total message count
            const box = await connection.openBox(folder);
            const totalCount = (box as any).messages?.total || 0;

            let searchCriteria: any[] = ["ALL"];
            let fetchOptions: any = {
                bodies: ["HEADER", "TEXT", ""],
                markSeen: false,
                struct: true,
            };

            // If lastUid is provided, fetch only newer emails (incremental sync)
            if (options.lastUid && options.lastUid > 0) {
                searchCriteria = [["UID", `${options.lastUid + 1}:*`]];
            } else if (options.limit) {
                // For initial fetch, get last N emails
                fetchOptions = { ...fetchOptions, last: options.limit };
            } else {
                // Default: fetch last 100 emails
                fetchOptions = { ...fetchOptions, last: 100 };
            }

            const messages = await connection.search(searchCriteria, fetchOptions);

            // Process emails in batches to avoid memory issues
            const emails: any[] = [];
            let lastUid = options.lastUid || 0;

            for (let i = 0; i < messages.length; i += batchSize) {
                const batch = messages.slice(i, i + batchSize);
                const batchEmails = await Promise.all(
                    batch.map(async (message) => {
                        const all = message.parts.find((part: any) => part.which === "") ||
                            message.parts.find((part: any) => part.which === "TEXT");
                        const uid = message.attributes.uid;

                        if (uid > lastUid) lastUid = uid;

                        if (all && all.body) {
                            const idHeader = "Imap-Id: " + uid + "\r\n";
                            const parsed = await simpleParser(idHeader + all.body);

                            return {
                                id: `${localFolder}:${uid}`,
                                uid,
                                subject: parsed.subject || "(No Subject)",
                                from: {
                                    name: parsed.from?.value[0]?.name || parsed.from?.text || config.email,
                                    email: parsed.from?.value[0]?.address || config.email,
                                },
                                to: Array.isArray(parsed.to)
                                    ? parsed.to.map((t: any) => ({
                                        name: t.name || t.address,
                                        email: t.address,
                                    }))
                                    : parsed.to?.value?.map((v: any) => ({
                                        name: v.name || v.address,
                                        email: v.address,
                                    })) || [],
                                date: parsed.date || new Date(),
                                text: parsed.text,
                                html: parsed.html,
                                folder: localFolder,
                                read: message.attributes.flags.includes('\\Seen'),
                                flagged: message.attributes.flags.includes('\\Flagged'),
                                hasAttachments: parsed.attachments && parsed.attachments.length > 0,
                                attachments: parsed.attachments?.map((att: any) => ({
                                    id: `att_${Date.now()}_${Math.random().toString(36).substr(2, 9)}`,
                                    name: att.filename || 'unnamed',
                                    type: att.contentType || 'application/octet-stream',
                                    size: att.size ? `${(att.size / 1024).toFixed(1)} KB` : 'Unknown',
                                    content: att.content?.toString('base64'),
                                })) || [],
                            };
                        }
                        return null;
                    })
                );

                emails.push(...batchEmails.filter(e => e !== null));
            }

            connection.end();

            return {
                emails,
                totalCount,
                lastUid,
                hasMore: emails.length >= (options.limit || 100),
            };
        } catch (error) {
            if (!options.silentErrors) {
                console.error("Error fetching emails:", error);
            }
            throw error;
        }
    }

    async syncEmails(config: EmailConfig, lastSyncUid: number = 0): Promise<FetchResult> {
        // Incremental sync - only fetch emails newer than lastSyncUid
        return this.connectAndFetch(config, {
            lastUid: lastSyncUid,
            folder: "INBOX",
        });
    }

    async fetchEmailBatch(config: EmailConfig, start: number, limit: number = 50): Promise<FetchResult> {
        // Fetch a specific batch of emails (for pagination)
        return this.connectAndFetch(config, {
            limit: start + limit,
            folder: "INBOX",
        });
    }

    async fetchPopEmails(config: EmailConfig, options: FetchOptions = {}): Promise<FetchResult> {
        const host = config.popHost || config.host;
        const port = config.popPort || config.port || 995;
        const enabletls = config.popTls ?? config.tls ?? true;
        const limit = options.limit || 100;

        return new Promise((resolve, reject) => {
            const client: any = new (POP3Client as any)(port, host, {
                enabletls,
                ignoretlserrs: true,
            });

            const emails: any[] = [];
            const uidlMap = new Map<number, string>();
            let messageNumbers: number[] = [];
            let totalCount = 0;
            let currentIndex = 0;

            const finish = () => {
                try {
                    client.quit();
                } catch {
                    // ignore
                }
            };

            const next = () => {
                currentIndex += 1;
                if (currentIndex >= messageNumbers.length) {
                    resolve({
                        emails,
                        totalCount,
                        lastUid: messageNumbers[messageNumbers.length - 1] || 0,
                        hasMore: totalCount > emails.length,
                    });
                    finish();
                    return;
                }
                client.retr(messageNumbers[currentIndex]);
            };

            client.on("error", (err: any) => {
                finish();
                reject(err);
            });

            client.on("connect", (status: boolean, rawdata: any) => {
                if (!status) {
                    finish();
                    reject(new Error(rawdata || "POP bağlantısı başarısız"));
                    return;
                }
                client.login(config.email, config.password);
            });

            client.on("login", (status: boolean, rawdata: any) => {
                if (!status) {
                    finish();
                    reject(new Error(rawdata || "POP giriş başarısız"));
                    return;
                }
                client.uidl();
            });

            client.on("uidl", (status: boolean, msgcount: number, msgnumber: any, data: any, rawdata: any) => {
                if (!status) {
                    finish();
                    reject(new Error(rawdata || "POP UIDL başarısız"));
                    return;
                }

                totalCount = msgcount || 0;

                if (!Array.isArray(data) || data.length === 0) {
                    resolve({ emails: [], totalCount, lastUid: 0, hasMore: false });
                    finish();
                    return;
                }

                data.forEach((item: any[]) => {
                    const num = Number(item[0]);
                    if (Number.isFinite(num)) {
                        uidlMap.set(num, String(item[1]));
                    }
                });

                messageNumbers = data
                    .map((item: any[]) => Number(item[0]))
                    .filter((num: number) => Number.isFinite(num));

                if (limit && messageNumbers.length > limit) {
                    messageNumbers = messageNumbers.slice(-limit);
                }

                if (messageNumbers.length === 0) {
                    resolve({ emails: [], totalCount, lastUid: 0, hasMore: false });
                    finish();
                    return;
                }

                currentIndex = 0;
                client.retr(messageNumbers[currentIndex]);
            });

            client.on("retr", async (status: boolean, msgnumber: number, data: any, rawdata: any) => {
                if (!status) {
                    next();
                    return;
                }

                try {
                    const parsed = await simpleParser(data);
                    const uidl = uidlMap.get(Number(msgnumber)) || `pop_${msgnumber}`;
                    emails.push({
                        id: uidl,
                        uid: msgnumber,
                        subject: parsed.subject || "(No Subject)",
                        from: {
                            name: parsed.from?.value[0]?.name || parsed.from?.text || config.email,
                            email: parsed.from?.value[0]?.address || config.email,
                        },
                        to: Array.isArray(parsed.to)
                            ? parsed.to.map((t: any) => ({
                                name: t.name || t.address,
                                email: t.address,
                            }))
                            : parsed.to?.value?.map((v: any) => ({
                                name: v.name || v.address,
                                email: v.address,
                            })) || [],
                        date: parsed.date || new Date(),
                        text: parsed.text,
                        html: parsed.html,
                        folder: "inbox",
                        read: true,
                        flagged: false,
                        hasAttachments: parsed.attachments && parsed.attachments.length > 0,
                        attachments: parsed.attachments?.map((att: any) => ({
                            id: `att_${Date.now()}_${Math.random().toString(36).substr(2, 9)}`,
                            name: att.filename || "unnamed",
                            type: att.contentType || "application/octet-stream",
                            size: att.size ? `${(att.size / 1024).toFixed(1)} KB` : "Unknown",
                            content: att.content?.toString("base64"),
                        })) || [],
                    });
                } catch {
                    // ignore parse error for single message
                }

                next();
            });
        });
    }

    async sendEmail(config: any, mailOptions: any) {
        const smtpHost = config.smtpHost || config.host?.replace("imap", "smtp");
        const smtpPort = config.smtpPort || (config.smtpSecure ? 465 : 587);
        const transporter = nodemailer.createTransport({
            host: smtpHost,
            port: smtpPort,
            secure: Boolean(config.smtpSecure), // true for 465, false for other ports
            tls: {
                rejectUnauthorized: false
            },
            auth: config.accessToken
                ? {
                    user: config.email,
                    type: 'OAuth2',
                    accessToken: config.accessToken,
                }
                : {
                    user: config.email,
                    pass: config.password,
                },
        });

        const info = await transporter.sendMail({
            from: config.email, // sender address
            to: mailOptions.to, // list of receivers
            subject: mailOptions.subject, // Subject line
            text: mailOptions.text, // plain text body
            html: mailOptions.html, // html body
        });

        return info;
    }
    async moveEmail(config: EmailConfig, uid: number, sourceFolder: string, targetFolder: string) {
        const imapConfig = this.createImapConfig(config);

        try {
            const connection = await imaps.connect(imapConfig);
            await connection.openBox(sourceFolder);
            await connection.moveMessage(uid.toString(), targetFolder);
            connection.end();
            return true;
        } catch (error) {
            console.error("Error moving email:", error);
            throw error;
        }
    }

    async deleteEmail(config: EmailConfig, uid: number, sourceFolder: string) {
        const isGmail =
            config.imapHost?.includes("gmail") ||
            config.host?.includes("gmail") ||
            config.email?.endsWith("@gmail.com");
        const targetFolder = isGmail ? "[Gmail]/Trash" : "Trash";
        // For now, let's just mark as Deleted if move fails or if we want soft delete

        const imapConfig = this.createImapConfig(config);
        try {
            const connection = await imaps.connect(imapConfig);
            await connection.openBox(sourceFolder);
            try {
                // Try moving to Trash (Gmail style)
                await connection.moveMessage(uid.toString(), targetFolder);
            } catch (moveError) {
                // Fallback: Add \Deleted flag
                await connection.addFlags(uid, "\\Deleted");
            }
            connection.end();
            return true;
        } catch (error) {
            console.error("Error deleting email:", error);
            throw error;
        }
    }

    async addFlags(config: EmailConfig, uid: number, folder: string, flags: string[]) {
        const imapConfig = this.createImapConfig(config);
        try {
            const connection = await imaps.connect(imapConfig);
            await connection.openBox(folder);
            await connection.addFlags(uid, flags);
            connection.end();
            return true;
        } catch (error) {
            console.error("Error adding flags:", error);
            throw error;
        }
    }

    async removeFlags(config: EmailConfig, uid: number, folder: string, flags: string[]) {
        const imapConfig = this.createImapConfig(config);
        try {
            const connection = await imaps.connect(imapConfig);
            await connection.openBox(folder);
            await connection.delFlags(uid, flags);
            connection.end();
            return true;
        } catch (error) {
            console.error("Error removing flags:", error);
            throw error;
        }
    }
}
