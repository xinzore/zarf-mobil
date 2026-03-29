import { app, BrowserWindow, ipcMain, Notification, Tray, nativeImage, Menu, NativeImage, session } from "electron";
import path from "path";
import { EmailService } from "./services/email";
import { DatabaseService } from "./services/database";
import { ConfigService, EmailAccount } from "./services/config";
import { AuthService } from "./services/auth";

const emailService = new EmailService();
let databaseService: DatabaseService;
let configService: ConfigService;
let authService: AuthService;

let mainWindow: BrowserWindow | null;
let tray: Tray | null = null;
let syncInterval: NodeJS.Timeout | null = null;
const PROTOCOL = "zarf";

// Default sync interval (5 minutes)
const DEFAULT_SYNC_INTERVAL = 5 * 60 * 1000;

if (process.platform === "linux") {
    const passwordStore = process.env.ZARF_PASSWORD_STORE || "basic";
    if (passwordStore) {
        // Allows working around broken keyring backends on some Linux setups.
        app.commandLine.appendSwitch("password-store", passwordStore);
        console.log(`Using password-store=${passwordStore}`);
    }
}

type PublicEmailAccount = Omit<EmailAccount, "password" | "accessToken" | "refreshToken"> & {
    hasPassword: boolean;
    hasAccessToken: boolean;
    hasRefreshToken: boolean;
};

function toPublicAccount(account: EmailAccount): PublicEmailAccount {
    const { password, accessToken, refreshToken, ...rest } = account;
    return {
        ...(rest as Omit<EmailAccount, "password" | "accessToken" | "refreshToken">),
        hasPassword: Boolean(password),
        hasAccessToken: Boolean(accessToken),
        hasRefreshToken: Boolean(refreshToken),
    };
}

function redactSensitiveUrl(raw: string) {
    try {
        const parsed = new URL(raw);
        for (const key of ["code", "access_token", "refresh_token", "id_token", "client_secret"]) {
            if (parsed.searchParams.has(key)) {
                parsed.searchParams.set(key, "<redacted>");
            }
        }
        return parsed.toString();
    } catch {
        return raw
            .replace(/(code=)[^&]+/gi, "$1<redacted>")
            .replace(/(access_token=)[^&]+/gi, "$1<redacted>")
            .replace(/(refresh_token=)[^&]+/gi, "$1<redacted>")
            .replace(/(id_token=)[^&]+/gi, "$1<redacted>");
    }
}

async function resolveEmailConfig(input: any): Promise<any> {
    const email = input?.email as string | undefined;
    const stored = email
        ? await configService.getAccountByEmail(email)
        : await configService.getActiveAccount();

    const base: Partial<EmailAccount> = stored ? { ...stored } : {};
    const merged: any = { ...base, ...(input || {}) };

    // Treat empty secrets as "not provided" so stored secrets stay in effect.
    for (const key of ["password", "accessToken", "refreshToken"] as const) {
        const provided = input?.[key];
        if (provided === undefined || provided === "") {
            if ((base as any)[key] === undefined || (base as any)[key] === "") {
                delete merged[key];
            } else {
                merged[key] = (base as any)[key];
            }
        }
    }

    if (!merged.email) {
        throw new Error("Missing account email");
    }

    return merged;
}

function isAuthError(error: any) {
    const message = String(error?.message || error || "");
    const code = String(error?.code || "");
    const textCode = String(error?.textCode || "");
    const source = String(error?.source || "");

    if (source.toLowerCase() === "authentication") return true;
    if (textCode.toUpperCase() === "AUTHENTICATIONFAILED") return true;
    if (code.toUpperCase() === "EAUTH") return true; // nodemailer

    return /AUTHENTICATE|AUTHENTICATION|Invalid credentials|Invalid login/i.test(message);
}

function flattenErrors(error: any): any[] {
    if (!error) return [];

    const result: any[] = [];
    const queue: any[] = [error];
    const seen = new Set<any>();

    while (queue.length > 0) {
        const current = queue.shift();
        if (!current || seen.has(current)) continue;
        seen.add(current);
        result.push(current);

        if (Array.isArray(current?.errors)) {
            for (const item of current.errors) queue.push(item);
        }
        if (current?.cause) {
            queue.push(current.cause);
        }
    }

    return result;
}

function formatIpcError(error: any, operation: string) {
    const issues = flattenErrors(error);
    const details: string[] = [];
    const endpoints: string[] = [];
    let combined = "";

    for (const issue of issues) {
        const code = String(issue?.code || issue?.errno || issue?.textCode || "").trim();
        const message = String(issue?.message || issue || "").trim();
        const endpoint =
            issue?.address && issue?.port
                ? `${issue.address}:${issue.port}`
                : issue?.host && issue?.port
                    ? `${issue.host}:${issue.port}`
                    : issue?.host || issue?.address || "";

        const detail = `${code ? `${code} ` : ""}${message}${endpoint ? ` (${endpoint})` : ""}`.trim();
        if (detail && !details.includes(detail)) details.push(detail);
        if (endpoint) endpoints.push(endpoint);

        combined += ` ${detail}`;
    }

    const upper = combined.toUpperCase();
    let lead = `${operation} hatası`;

    if (upper.includes("ENOTFOUND") || upper.includes("EAI_AGAIN")) {
        lead = `${operation} hatası: Sunucu adı çözümlenemedi`;
    } else if (upper.includes("ECONNREFUSED")) {
        lead = `${operation} hatası: Sunucu bağlantıyı reddetti`;
    } else if (upper.includes("ETIMEDOUT") || upper.includes("TIMEOUT")) {
        lead = `${operation} hatası: Sunucuya bağlantı zaman aşımına uğradı`;
    } else if (
        upper.includes("AUTHENTICATIONFAILED") ||
        upper.includes("INVALID CREDENTIALS") ||
        upper.includes("AUTHENTICATE") ||
        upper.includes("EAUTH")
    ) {
        lead = `${operation} hatası: Kimlik doğrulama başarısız`;
    } else if (
        upper.includes("SELF_SIGNED_CERT") ||
        upper.includes("CERT_HAS_EXPIRED") ||
        upper.includes("ERR_TLS_CERT_ALTNAME_INVALID") ||
        upper.includes("UNABLE_TO_VERIFY_LEAF_SIGNATURE")
    ) {
        lead = `${operation} hatası: TLS/SSL sertifika doğrulaması başarısız`;
    }

    const isLikelyCloudflareEdge = (endpoint: string) => {
        const host = endpoint.split(":")[0].replace(/^\[|\]$/g, "").trim().toLowerCase();
        if (!host) return false;
        if (host.startsWith("2606:4700:") || host.startsWith("2a06:98c")) return true;

        const ipv4 = host.match(/^(\d+)\.(\d+)\.(\d+)\.(\d+)$/);
        if (!ipv4) return false;

        const first = Number(ipv4[1]);
        const second = Number(ipv4[2]);

        // Cloudflare edge IPv4 ranges commonly seen on proxied records.
        if (first === 104 && second >= 16 && second <= 31) return true;
        if (first === 172 && second >= 64 && second <= 71) return true;
        if (first === 188 && second >= 114 && second <= 115) return true;
        if (first === 190 && second === 93) return true;
        if (first === 197 && second >= 234 && second <= 237) return true;
        if (first === 198 && second === 41) return true;
        return false;
    };

    const hasCloudflareEndpoint = endpoints.some(isLikelyCloudflareEdge);
    if (hasCloudflareEndpoint && (upper.includes("ETIMEDOUT") || upper.includes("ECONNREFUSED") || upper.includes("ENETUNREACH"))) {
        lead = `${operation} hatası: Mail hostu Cloudflare Proxy arkasında görünüyor`;
    }

    const detailText = details.slice(0, 3).join(" | ");
    const hint = hasCloudflareEndpoint
        ? " İpucu: Cloudflare'da mail host kaydını 'DNS only' (gri bulut) yapın."
        : "";

    return detailText ? `${lead}.${hint} Detay: ${detailText}` : `${lead}.${hint}`;
}

async function refreshAccessTokenForAccount(email: string) {
    const account = await configService.getAccountByEmail(email);
    if (!account?.refreshToken) return null;

    if (account.type === "google") {
        const refreshed = await authService.refreshGoogleToken(account.refreshToken);
        const updated = await configService.updateAccount(account.id, { accessToken: refreshed.access_token });
        return updated ? { account: updated, refreshed } : { account: { ...account, accessToken: refreshed.access_token }, refreshed };
    }

    if (account.type === "microsoft") {
        const refreshed = await authService.refreshMicrosoftToken(account.refreshToken);
        const updated = await configService.updateAccount(account.id, { accessToken: refreshed.access_token });
        return updated ? { account: updated, refreshed } : { account: { ...account, accessToken: refreshed.access_token }, refreshed };
    }

    return null;
}

async function resolveAndRunWithAuthRetry<T>(configInput: any, run: (resolved: any) => Promise<T>) {
    const resolved = await resolveEmailConfig(configInput);
    try {
        const result = await run(resolved);
        return { config: resolved, result };
    } catch (error) {
        if (!isAuthError(error)) throw error;

        const refreshed = await refreshAccessTokenForAccount(resolved.email);
        if (!refreshed?.account?.accessToken) throw error;

        const retryConfig = { ...resolved, accessToken: refreshed.account.accessToken };
        const result = await run(retryConfig);
        return { config: retryConfig, result };
    }
}

async function runImapActionWithAuthRetry<T>(account: EmailAccount, run: (resolved: EmailAccount) => Promise<T>) {
    try {
        return await run(account);
    } catch (error) {
        if (!isAuthError(error)) throw error;

        const refreshed = await refreshAccessTokenForAccount(account.email);
        if (!refreshed?.account?.accessToken) throw error;

        return await run({ ...account, accessToken: refreshed.account.accessToken });
    }
}

function getImapFolderName(folder: string | undefined, account?: EmailAccount) {
    const normalized = (folder || "inbox").toLowerCase();
    const isGmail =
        account?.type === "google" ||
        account?.email?.endsWith("@gmail.com") ||
        account?.host?.includes("gmail");

    if (normalized === "inbox") return "INBOX";
    if (normalized === "sent") return isGmail ? "[Gmail]/Sent Mail" : "Sent";
    if (normalized === "trash" || normalized === "deleted") {
        return isGmail ? "[Gmail]/Trash" : "Trash";
    }
    if (normalized === "spam") return isGmail ? "[Gmail]/Spam" : "Spam";
    if (normalized === "junk") return isGmail ? "[Gmail]/Spam" : "Junk";
    if (normalized === "archive") return isGmail ? "[Gmail]/All Mail" : "Archive";
    if (normalized === "drafts") return isGmail ? "[Gmail]/Drafts" : "Drafts";

    return folder || "INBOX";
}

function mergeFetchResults(primary: any, extra: any) {
    if (!extra) return primary;
    return {
        emails: [...(primary?.emails || []), ...(extra?.emails || [])],
        totalCount: Number(primary?.totalCount || 0) + Number(extra?.totalCount || 0),
        lastUid: Number(primary?.lastUid || 0),
        hasMore: Boolean(primary?.hasMore || extra?.hasMore),
    };
}

function isMissingMailboxError(error: any) {
    const textCode = String(error?.textCode || "").toUpperCase();
    const message = String(error?.message || error || "");
    return textCode === "NONEXISTENT" || /Unknown Mailbox/i.test(message);
}

async function fetchSentSnapshotWithRetry(configInput: any, accountHint?: EmailAccount, limit: number = 100) {
    const resolved = await resolveEmailConfig(configInput);
    if (resolved?.receiveProtocol === "pop") return null;

    const folderAccount = (accountHint || resolved) as EmailAccount;
    const sentFolder = getImapFolderName("sent", folderAccount) || "Sent";
    const folderCandidates = Array.from(
        new Set([sentFolder, "Sent", "Sent Items", "INBOX.Sent", "INBOX.Sent Items"])
    );

    let lastError: any = null;
    for (const folderName of folderCandidates) {
        try {
            const { result } = await resolveAndRunWithAuthRetry(
                resolved,
                (cfg) =>
                    emailService.connectAndFetch(cfg, {
                        folder: folderName,
                        limit,
                        silentErrors: true,
                    })
            );
            return result;
        } catch (error) {
            if (!isMissingMailboxError(error)) {
                lastError = error;
            }
        }
    }

    if (lastError) throw lastError;
    return null;
}

async function fetchSentSnapshotSafely(configInput: any, accountHint?: EmailAccount, limit: number = 100) {
    try {
        return await fetchSentSnapshotWithRetry(configInput, accountHint, limit);
    } catch (error) {
        const accountEmail = accountHint?.email || configInput?.email || "unknown";
        console.error(`Sent folder sync skipped for ${accountEmail}:`, error);
        return null;
    }
}

// Get icon path
function getIconPath() {
    return path.join(__dirname, "../icon/logo-512.png");
}

function getTrayIconPath() {
    return path.join(__dirname, "../icon/logo-32.png");
}

function createTrayIcon(): NativeImage {
    return nativeImage.createFromPath(getTrayIconPath());
}

function createAppMenu() {
    const template = [
        { role: "fileMenu" },
        { role: "editMenu" },
        { role: "viewMenu" },
        { role: "windowMenu" },
        { role: "help" },
    ] as Electron.MenuItemConstructorOptions[];

    Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

function createWindow() {
    mainWindow = new BrowserWindow({
        width: 1280,
        height: 900,
        icon: getIconPath(),
        webPreferences: {
            preload: path.join(__dirname, "preload.js"),
            contextIsolation: true,
            nodeIntegration: false,
        },
        show: false, // Don't show until ready
    });

    const startURL = app.isPackaged
        ? `file://${path.join(__dirname, "../out/index.html")}`
        : "http://localhost:3000";

    mainWindow.loadURL(startURL);

    mainWindow.once('ready-to-show', () => {
        if (mainWindow) {
            mainWindow.show();
            // Update badge on show
            updateBadge();
        }
    });

    const shouldOpenDevTools =
        !app.isPackaged && process.env.ZARF_OPEN_DEVTOOLS === "1";
    if (shouldOpenDevTools) {
        mainWindow.webContents.openDevTools();
    }

    mainWindow.on("closed", () => {
        mainWindow = null;
    });

    mainWindow.on("close", (event) => {
        // Hide to tray instead of closing (unless on macOS)
        if (process.platform !== "darwin") {
            event.preventDefault();
            if (mainWindow) {
                mainWindow.hide();
            }
        }
    });
}

function createTray() {
    // Create tray icon
    const icon = createTrayIcon();
    tray = new Tray(icon);

    // Create context menu for tray
    const contextMenu = Menu.buildFromTemplate([
        {
            label: "Göster",
            click: () => {
                if (mainWindow) {
                    mainWindow.show();
                    mainWindow.focus();
                }
            },
        },
        {
            label: "Yenile",
            click: async () => {
                await triggerBackgroundSync();
            },
        },
        { type: "separator" },
        {
            label: "Çıkış",
            click: () => {
                app.quit();
            },
        },
    ]);

    tray.setToolTip("Zarf");
    tray.setContextMenu(contextMenu);

    // Tray click shows window
    tray.on("click", () => {
        if (mainWindow) {
            if (mainWindow.isVisible()) {
                mainWindow.hide();
            } else {
                mainWindow.show();
                mainWindow.focus();
            }
        }
    });
}

// IPC handlers are registered directly in app.on("ready") block below

function createNotification(title: string, body: string) {
    if (Notification.isSupported()) {
        new Notification({
            title,
            body,
            icon: createTrayIcon(),
            silent: false,
        }).show();
    }
}

async function updateBadge() {
    if (!mainWindow) return;

    try {
        const activeAccount = await configService.getActiveAccount();
        if (!activeAccount) return;

        const unreadCount = await databaseService.getEmailsCount(activeAccount.email, "inbox");

        // Update badge count
        if (process.platform === "win32") {
            // Windows - Taskbar overlay
            // Note: Taskbar overlay requires Windows 7+
            // This is handled via mainWindow.setOverlayIcon if needed
        }

        // macOS - Dock badge
        // @ts-ignore - setBadgeCount is macOS only
        if (typeof mainWindow.setBadgeCount === 'function') {
            // @ts-ignore
            mainWindow.setBadgeCount(unreadCount);
            // @ts-ignore
            mainWindow.setBadgeString(unreadCount > 0 ? unreadCount.toString() : "");
        }

        // Send to renderer for in-app notification
        if (mainWindow && mainWindow.webContents) {
            mainWindow.webContents.send("badge:update", unreadCount);
        }
    } catch (error) {
        console.error("Error updating badge:", error);
    }
}

async function triggerBackgroundSync(): Promise<number> {
    try {
        const accounts = await configService.getAccounts();
        const settings = await configService.getSettings();
        let newEmailsCount = 0;

        for (const account of accounts) {
            if (!account.isActive) continue;

            const config = {
                email: account.email,
                password: account.password,
                host: account.imapHost || account.host,
                port: account.imapPort || account.port,
                tls: account.imapTls ?? account.tls,
                accessToken: account.accessToken,
                refreshToken: account.refreshToken,
                imapHost: account.imapHost || account.host,
                imapPort: account.imapPort || account.port,
                imapTls: account.imapTls ?? account.tls,
                popHost: account.popHost,
                popPort: account.popPort,
                popTls: account.popTls,
                receiveProtocol: account.receiveProtocol || "imap",
            };

            const syncState = await databaseService.getSyncState(account.email);
            const lastUid = syncState?.lastSyncUid || 0;

            try {
                const { result: inboxResult } = await resolveAndRunWithAuthRetry(config, (cfg) =>
                    account.receiveProtocol === "pop"
                        ? emailService.fetchPopEmails(cfg, { limit: 100 })
                        : emailService.syncEmails(cfg, lastUid)
                );

                const sentResult =
                    account.receiveProtocol === "pop"
                        ? null
                        : await fetchSentSnapshotSafely(config, account, 100);
                const combinedResult = mergeFetchResults(inboxResult, sentResult);

                // Check for new emails
                if (combinedResult.emails.length > 0) {
                    const saveResult = await databaseService.saveEmails(combinedResult.emails, account.email);
                    const insertedSet = new Set(saveResult.newlyInserted.map((id) => String(id)));

                    // Only count and notify new inbox emails.
                    const actuallyNewCount = inboxResult.emails.filter((e: any) =>
                        insertedSet.has(String(e.id))
                    ).length;
                    newEmailsCount += actuallyNewCount;

                    // Show notifications only for new inbox emails.
                    if (actuallyNewCount > 0 && settings.notifications) {
                        const newEmail = inboxResult.emails.find((e: any) =>
                            insertedSet.has(String(e.id))
                        );
                        if (newEmail) {
                            createNotification(
                                "Yeni E-posta",
                                `${account.email}: "${newEmail.subject}" konulu e-posta alındı`
                            );
                        }
                    }
                }
            } catch (error) {
                console.error(`Error syncing account ${account.email}:`, error);
            }
        }

        // Update badge after sync
        updateBadge();

        return newEmailsCount;
    } catch (error) {
        console.error("Error in background sync:", error);
        return 0;
    }
}

function startAutoSync(intervalMs: number = DEFAULT_SYNC_INTERVAL) {
    // Clear existing interval
    if (syncInterval) {
        clearInterval(syncInterval);
    }

    // Start new interval
    syncInterval = setInterval(async () => {
        const settings = await configService.getSettings();
        if (settings.autoSync) {
            await triggerBackgroundSync();
        }
    }, intervalMs);

    console.log(`Auto-sync started with interval: ${intervalMs / 1000 / 60} minutes`);
}

function stopAutoSync() {
    if (syncInterval) {
        clearInterval(syncInterval);
        syncInterval = null;
        console.log("Auto-sync stopped");
    }
}

function handleDeepLinkFromArgv(argv: string[]) {
    const deepLink = argv.find((arg) => arg.startsWith(`${PROTOCOL}://`));
    if (deepLink) {
        console.log("Deep link from argv:", redactSensitiveUrl(deepLink));
        authService.handleOAuthCallback(deepLink);
    }
}

function registerProtocolHandler() {
    let success = false;
    if (process.defaultApp) {
        const appPath = path.resolve(process.argv[1]);
        console.log("Dev mode protocol registration:", { appPath, execPath: process.execPath });
        success = app.setAsDefaultProtocolClient(PROTOCOL, process.execPath, [appPath]);
    } else {
        success = app.setAsDefaultProtocolClient(PROTOCOL);
    }
    console.log(`Protocol '${PROTOCOL}' registration success:`, success);

    app.on("open-url", (event, url) => {
        event.preventDefault();
        console.log("Received open-url:", redactSensitiveUrl(url));
        authService.handleOAuthCallback(url);
    });

    app.on("second-instance", (_event, argv) => {
        const redactedArgv = argv.map((arg) =>
            arg.startsWith(`${PROTOCOL}://`) ? redactSensitiveUrl(arg) : arg
        );
        console.log("Second instance args:", redactedArgv);
        handleDeepLinkFromArgv(argv);
        if (mainWindow) {
            if (!mainWindow.isVisible()) mainWindow.show();
            mainWindow.focus();
        }
    });
}

app.on("ready", async () => {
    const gotLock = app.requestSingleInstanceLock();
    if (!gotLock) {
        app.quit();
        return;
    }
    // Set app user model id for Windows notifications
    if (process.platform === "win32") {
        app.setAppUserModelId("com.example.zarf");
    }

    databaseService = new DatabaseService();
    configService = new ConfigService();
    authService = new AuthService();

    registerProtocolHandler();
    // IPC handlers registered below in this block
    handleDeepLinkFromArgv(process.argv);

    createWindow();
    createTray();
    createAppMenu();

    // Start auto-sync
    const settings = await configService.getSettings();
    if (settings.autoSync) {
        startAutoSync(settings.syncInterval * 60 * 1000);
    }

    app.on("activate", () => {
        if (mainWindow === null) createWindow();
    });

    ipcMain.handle("email:fetch", async (_, config, options) => {
        try {
            const { config: resolved, result: primaryResult } = await resolveAndRunWithAuthRetry(
                config,
                (cfg) => emailService.connectAndFetch(cfg, options)
            );

            const requestedFolder = String(options?.folder || "INBOX").toUpperCase();
            const shouldIncludeSent =
                resolved?.receiveProtocol !== "pop" && requestedFolder === "INBOX";
            const sentResult = shouldIncludeSent
                ? await fetchSentSnapshotSafely(resolved, resolved as EmailAccount, options?.limit || 100)
                : null;
            const result = mergeFetchResults(primaryResult, sentResult);

            await databaseService.saveEmails(result.emails, resolved.email);
            await updateBadge();
            return result;
        } catch (error) {
            console.error("email:fetch failed:", error);
            throw new Error(formatIpcError(error, "E-posta alma"));
        }
    });

    ipcMain.handle("email:sync", async (_, config) => {
        try {
            const { config: resolved, result: inboxResult } = await resolveAndRunWithAuthRetry(config, async (cfg) => {
                const syncState = await databaseService.getSyncState(cfg.email);
                const lastUid = syncState?.lastSyncUid || 0;
                return cfg?.receiveProtocol === "pop"
                    ? await emailService.fetchPopEmails(cfg, { limit: 100 })
                    : await emailService.syncEmails(cfg, lastUid);
            });

            const sentResult =
                resolved?.receiveProtocol === "pop"
                    ? null
                    : await fetchSentSnapshotSafely(resolved, resolved as EmailAccount, 100);
            const result = mergeFetchResults(inboxResult, sentResult);

            await databaseService.saveEmails(result.emails, resolved.email);
            await updateBadge();
            return result;
        } catch (error) {
            console.error("email:sync failed:", error);
            throw new Error(formatIpcError(error, "Senkronizasyon"));
        }
    });

    ipcMain.handle("email:fetch-batch", async (_, config, start, limit) => {
        try {
            const { config: resolved, result } = await resolveAndRunWithAuthRetry(
                config,
                (cfg) => emailService.fetchEmailBatch(cfg, start, limit)
            );
            await databaseService.saveEmails(result.emails, resolved.email);
            return result;
        } catch (error) {
            console.error("email:fetch-batch failed:", error);
            throw new Error(formatIpcError(error, "Toplu e-posta alma"));
        }
    });

    ipcMain.handle("email:fetch-pop", async (_, config, options) => {
        try {
            const { config: resolved, result } = await resolveAndRunWithAuthRetry(
                config,
                (cfg) => emailService.fetchPopEmails(cfg, options)
            );
            await databaseService.saveEmails(result.emails, resolved.email);
            await updateBadge();
            return result;
        } catch (error) {
            console.error("email:fetch-pop failed:", error);
            throw new Error(formatIpcError(error, "POP e-posta alma"));
        }
    });

    ipcMain.handle("email:mark-read", async (_, id, accountEmail) => {
        await databaseService.markEmailAsRead(id, accountEmail);

        // Sync to IMAP
        try {
            const account = accountEmail
                ? await configService.getAccountByEmail(accountEmail)
                : await configService.getActiveAccount();
            const email = await databaseService.getEmail(id, accountEmail);
            if (account && email) {
                if (account.receiveProtocol === "pop") {
                    await updateBadge();
                    return;
                }
                const uid = email.uid || Number(email.id);
                const sourceFolder = getImapFolderName(email.folder, account);
                if (Number.isFinite(uid)) {
                    await runImapActionWithAuthRetry(account, (cfg) =>
                        emailService.addFlags(cfg, uid, sourceFolder, ["\\Seen"])
                    );
                }
            }
        } catch (err) {
            console.error("Failed to sync mark-read:", err);
        }

        await updateBadge();
    });

    ipcMain.handle("email:toggle-star", async (_, id, accountEmail) => {
        const isStarred = await databaseService.toggleStar(id, accountEmail);

        // Sync to IMAP
        try {
            const account = accountEmail
                ? await configService.getAccountByEmail(accountEmail)
                : await configService.getActiveAccount();
            const email = await databaseService.getEmail(id, accountEmail);
            if (account && email) {
                if (account.receiveProtocol === "pop") {
                    return isStarred;
                }
                const uid = email.uid || Number(email.id);
                const sourceFolder = getImapFolderName(email.folder, account);
                if (Number.isFinite(uid)) {
                    await runImapActionWithAuthRetry(account, (cfg) =>
                        isStarred
                            ? emailService.addFlags(cfg, uid, sourceFolder, ["\\Flagged"])
                            : emailService.removeFlags(cfg, uid, sourceFolder, ["\\Flagged"])
                    );
                }
            }
        } catch (err) {
            console.error("Failed to sync star:", err);
        }

        return isStarred;
    });

    ipcMain.handle("email:move-folder", async (_, id, folder, accountEmail) => {
        const email = await databaseService.getEmail(id, accountEmail);
        const oldFolder = email?.folder || "inbox";

        await databaseService.moveToFolder(id, folder, accountEmail);

        // Sync to IMAP
        try {
            const account = accountEmail
                ? await configService.getAccountByEmail(accountEmail)
                : await configService.getActiveAccount();
            if (account && email) {
                if (account.receiveProtocol === "pop") {
                    return;
                }
                const uid = email.uid || Number(email.id);
                const sourceFolder = getImapFolderName(oldFolder, account);
                const targetFolder = getImapFolderName(folder, account);
                if (Number.isFinite(uid)) {
                    await runImapActionWithAuthRetry(account, (cfg) =>
                        emailService.moveEmail(cfg, uid, sourceFolder, targetFolder)
                    );
                }
            }
        } catch (err) {
            console.error("Failed to sync move:", err);
        }
    });

    ipcMain.handle("email:delete", async (_, id, accountEmail) => {
        const email = await databaseService.getEmail(id, accountEmail);

        await databaseService.deleteEmail(id, accountEmail);

        // Sync to IMAP
        try {
            const account = accountEmail
                ? await configService.getAccountByEmail(accountEmail)
                : await configService.getActiveAccount();
            if (account && email) {
                if (account.receiveProtocol === "pop") {
                    await updateBadge();
                    return;
                }
                const uid = email.uid || Number(email.id);
                const sourceFolder = getImapFolderName(email.folder, account);
                if (Number.isFinite(uid)) {
                    await runImapActionWithAuthRetry(account, (cfg) =>
                        emailService.deleteEmail(cfg, uid, sourceFolder)
                    );
                }
            }
        } catch (err) {
            console.error("Failed to sync delete:", err);
        }

        await updateBadge();
    });

    ipcMain.handle("sync:get-state", async (_, accountEmail) => {
        return await databaseService.getSyncState(accountEmail);
    });

    ipcMain.handle("sync:get-all-states", async () => {
        return await databaseService.getAllSyncStates();
    });

    // Search and filter
    ipcMain.handle("email:search", async (_, query, accountEmail, limit) => {
        return await databaseService.searchEmails(query, accountEmail, limit);
    });

    ipcMain.handle("email:filter", async (_, filters, limit, skip) => {
        return await databaseService.filterEmails(filters, limit, skip);
    });

    ipcMain.handle("email:send", async (_, { config, mailOptions }) => {
        const { config: resolved, result: info } = await resolveAndRunWithAuthRetry(
            config,
            (cfg) => emailService.sendEmail(cfg, mailOptions)
        );

        // Create local email representation
        const sentEmail = {
            id: `sent_${Date.now()}_${Math.random().toString(36).substr(2, 9)}`,
            uid: Date.now(), // Provisional UID
            subject: mailOptions.subject,
            from: {
                name: resolved.email.split('@')[0], // Simple name fallback
                email: resolved.email
            },
            to: typeof mailOptions.to === 'string'
                ? [{ name: mailOptions.to, email: mailOptions.to }]
                : mailOptions.to.map((email: string) => ({ name: email, email })),
            date: new Date(),
            text: mailOptions.text,
            html: mailOptions.html,
            folder: "sent",
            read: true,
            flagged: false,
            hasAttachments: mailOptions.attachments && mailOptions.attachments.length > 0,
            attachments: mailOptions.attachments || [] // Ideally process these similarly if needed
        };

        await databaseService.saveEmails([sentEmail], resolved.email);
        return info;
    });

    // Auth Handlers
    ipcMain.handle("auth:google", async () => {
        try {
            const { tokens, user } = await authService.startGoogleAuth();

            if (!tokens?.access_token) {
                throw new Error("Google OAuth başarısız: access_token alınamadı");
            }
            if (!user?.email) {
                throw new Error("Google OAuth başarısız: kullanıcı e-postası alınamadı");
            }

            const accounts = await configService.getAccounts();
            const existing = accounts.find((a) => a.email === user.email);

            const updates: Partial<EmailAccount> = {
                email: user.email,
                name: user.name || user.email.split("@")[0],
                ...(user.picture ? { avatar: user.picture } : {}),
                isActive: true,
                type: "google",
                receiveProtocol: "imap",
                accessToken: tokens.access_token,
                ...(tokens.refresh_token ? { refreshToken: tokens.refresh_token } : {}),
                host: "imap.gmail.com",
                port: 993,
                tls: true,
                imapHost: "imap.gmail.com",
                imapPort: 993,
                imapTls: true,
                smtpHost: "smtp.gmail.com",
                smtpPort: 587,
                smtpSecure: false,
            };

            const saved = existing
                ? await configService.updateAccount(existing.id, updates)
                : await configService.addAccount({
                    ...updates,
                    password: "",
                } as any);

            if (!saved) {
                throw new Error("Google hesabı kaydedilemedi");
            }

            await configService.setActiveAccount(saved.id);

            const inboxResult = await emailService.connectAndFetch(saved, { limit: 100 });
            const sentResult = await fetchSentSnapshotSafely(saved, saved, 100);
            const result = mergeFetchResults(inboxResult, sentResult);
            await databaseService.saveEmails(result.emails, saved.email);
            await updateBadge();

            return {
                user: { email: user.email, name: user.name, picture: user.picture },
                account: toPublicAccount(saved),
                result,
            };
        } catch (error) {
            console.error("auth:google failed:", error);
            throw new Error(formatIpcError(error, "Google bağlantısı"));
        }
    });
    ipcMain.handle("auth:microsoft", async () => {
        try {
            const { tokens, user } = await authService.startMicrosoftAuth();

            if (!tokens?.access_token) {
                throw new Error("Microsoft OAuth başarısız: access_token alınamadı");
            }
            if (!user?.email) {
                throw new Error("Microsoft OAuth başarısız: kullanıcı e-postası alınamadı");
            }

            const accounts = await configService.getAccounts();
            const existing = accounts.find((a) => a.email === user.email);

            const updates: Partial<EmailAccount> = {
                email: user.email,
                name: user.name || user.email.split("@")[0],
                ...(user.picture ? { avatar: user.picture } : {}),
                isActive: true,
                type: "microsoft",
                receiveProtocol: "imap",
                accessToken: tokens.access_token,
                ...(tokens.refresh_token ? { refreshToken: tokens.refresh_token } : {}),
                host: "outlook.office365.com",
                port: 993,
                tls: true,
                imapHost: "outlook.office365.com",
                imapPort: 993,
                imapTls: true,
                smtpHost: "smtp.office365.com",
                smtpPort: 587,
                smtpSecure: false,
            };

            const saved = existing
                ? await configService.updateAccount(existing.id, updates)
                : await configService.addAccount({
                    ...updates,
                    password: "",
                } as any);

            if (!saved) {
                throw new Error("Microsoft hesabı kaydedilemedi");
            }

            await configService.setActiveAccount(saved.id);

            const inboxResult = await emailService.connectAndFetch(saved, { limit: 100 });
            const sentResult = await fetchSentSnapshotSafely(saved, saved, 100);
            const result = mergeFetchResults(inboxResult, sentResult);
            await databaseService.saveEmails(result.emails, saved.email);
            await updateBadge();

            return {
                user: { email: user.email, name: user.name, picture: user.picture },
                account: toPublicAccount(saved),
                result,
            };
        } catch (error) {
            console.error("auth:microsoft failed:", error);
            throw new Error(formatIpcError(error, "Microsoft bağlantısı"));
        }
    });

    ipcMain.handle("email:list-local", async (_, accountEmail, folder, limit, skip) => {
        return await databaseService.getEmails(accountEmail, folder, limit, skip);
    });

    // Settings with auto-sync management
    ipcMain.handle("settings:update", async (_, settings) => {
        const result = await configService.updateSettings(settings);

        // Handle auto-sync settings change
        if (settings.autoSync !== undefined || settings.syncInterval !== undefined) {
            const updatedSettings = await configService.getSettings();
            if (updatedSettings.autoSync) {
                startAutoSync(updatedSettings.syncInterval * 60 * 1000);
            } else {
                stopAutoSync();
            }
        }

        return result;
    });

    ipcMain.handle("settings:get", async () => {
        return await configService.getSettings();
    });

    // Manual sync trigger from renderer
    ipcMain.handle("sync:trigger", async () => {
        return await triggerBackgroundSync();
    });

    // Account management
    ipcMain.handle("account:add", async (_, account) => {
        const created = await configService.addAccount(account);
        return toPublicAccount(created);
    });

    ipcMain.handle("account:update", async (_, id, updates) => {
        const updated = await configService.updateAccount(id, updates);
        return updated ? toPublicAccount(updated) : null;
    });

    ipcMain.handle("account:delete", async (_, id) => {
        return await configService.deleteAccount(id);
    });

    ipcMain.handle("account:get-all", async () => {
        const accounts = await configService.getAccounts();
        return accounts.map(toPublicAccount);
    });

    ipcMain.handle("account:get", async (_, id) => {
        const account = await configService.getAccount(id);
        return account ? toPublicAccount(account) : null;
    });

    ipcMain.handle("account:get-active", async () => {
        const account = await configService.getActiveAccount();
        return account ? toPublicAccount(account) : null;
    });

    ipcMain.handle("account:set-active", async (_, id) => {
        const result = await configService.setActiveAccount(id);
        if (result) {
            await updateBadge();
        }
        return result;
    });

    // Get unread count
    ipcMain.handle("email:get-unread-count", async (_, accountEmail) => {
        return await databaseService.getEmailsCount(accountEmail, "inbox");
    });

    // Token refresh handlers
    ipcMain.handle("auth:refresh-google", async (_, accountEmail?: string) => {
        const account = accountEmail
            ? await configService.getAccountByEmail(accountEmail)
            : await configService.getActiveAccount();
        if (!account) throw new Error("Account not found");
        if (!account.refreshToken) throw new Error("No refresh token");

        const refreshed = await authService.refreshGoogleToken(account.refreshToken);
        await configService.updateAccount(account.id, { accessToken: refreshed.access_token });
        return refreshed;
    });

    ipcMain.handle("auth:refresh-microsoft", async (_, accountEmail?: string) => {
        const account = accountEmail
            ? await configService.getAccountByEmail(accountEmail)
            : await configService.getActiveAccount();
        if (!account) throw new Error("Account not found");
        if (!account.refreshToken) throw new Error("No refresh token");

        const refreshed = await authService.refreshMicrosoftToken(account.refreshToken);
        await configService.updateAccount(account.id, { accessToken: refreshed.access_token });
        return refreshed;
    });
});

app.on("window-all-closed", () => {
    if (process.platform !== "darwin") {
        app.quit();
    }
});

app.on("before-quit", () => {
    // Cleanup
    stopAutoSync();
    if (tray) {
        tray.destroy();
        tray = null;
    }
});
