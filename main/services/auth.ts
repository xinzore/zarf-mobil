import { shell } from "electron";
import http from "http";
import https from "https";
import url from "url";
import * as querystring from "querystring";
import crypto from "crypto";
import fs from "fs";
import path from "path";

function getEnv(name: string, fallback = "") {
    return (process.env[name] || fallback).trim();
}

const DEFAULT_GOOGLE_CLIENT_ID = "878050680088-7ocvsm5kbm1ls5iutteoj4j38k3f8uth.apps.googleusercontent.com";
const DEFAULT_MICROSOFT_CLIENT_ID = "c35ea0be-89de-4183-ac49-3e8dbc912d6a";

const GOOGLE_CLIENT_ID = getEnv("GOOGLE_CLIENT_ID", DEFAULT_GOOGLE_CLIENT_ID);
const GOOGLE_CLIENT_SECRET = getEnv("GOOGLE_CLIENT_SECRET"); // Optional for desktop PKCE.
const GOOGLE_REDIRECT_URI = getEnv("GOOGLE_REDIRECT_URI", "http://127.0.0.1:5000/auth/google/callback");

const MICROSOFT_CLIENT_ID = getEnv("MICROSOFT_CLIENT_ID", DEFAULT_MICROSOFT_CLIENT_ID);
const MICROSOFT_CLIENT_SECRET = getEnv("MICROSOFT_CLIENT_SECRET"); // Public client + PKCE can stay empty.
const MICROSOFT_REDIRECT_URI = getEnv("MICROSOFT_REDIRECT_URI", "http://localhost:5001/auth/microsoft/callback");

export class AuthService {
    private server: http.Server | null = null;
    private pkceStore = new Map<string, string>();
    private pendingOAuth:
        | { params: OAuthParams; resolve: (value: any) => void; reject: (reason?: any) => void; timeoutId?: NodeJS.Timeout }
        | null = null;

    private assertGoogleConfig() {
        if (!GOOGLE_CLIENT_ID) {
            throw new Error("Google OAuth ayarlari eksik. GOOGLE_CLIENT_ID tanimlayin.");
        }
    }

    private assertMicrosoftConfig() {
        if (!MICROSOFT_CLIENT_ID) {
            throw new Error("Microsoft OAuth ayarlari eksik. MICROSOFT_CLIENT_ID tanimlayin.");
        }
    }

    async startGoogleAuth(): Promise<any> {
        this.assertGoogleConfig();
        return this.startOAuthFlow({
            authorizeUrl: "https://accounts.google.com/o/oauth2/v2/auth",
            tokenUrl: "https://oauth2.googleapis.com/token",
            clientId: GOOGLE_CLIENT_ID,
            clientSecret: GOOGLE_CLIENT_SECRET,
            redirectUri: GOOGLE_REDIRECT_URI,
            scope: [
                "https://mail.google.com/",
                "https://www.googleapis.com/auth/userinfo.email",
                "https://www.googleapis.com/auth/userinfo.profile",
            ],
            userInfoUrl: "https://www.googleapis.com/oauth2/v2/userinfo",
            userInfoMapper: (data: any) => ({
                email: data.email,
                name: data.name,
                picture: data.picture,
            }),
            authQuery: {
                access_type: "offline",
                prompt: "consent",
            },
            pkce: true,
            publicClient: true,
            responseMode: "query",
        });
    }

    async refreshGoogleToken(refreshToken: string): Promise<{ access_token: string; expires_in: number }> {
        this.assertGoogleConfig();
        const tokenParams = new URLSearchParams();
        tokenParams.append("client_id", GOOGLE_CLIENT_ID);
        if (GOOGLE_CLIENT_SECRET) {
            tokenParams.append("client_secret", GOOGLE_CLIENT_SECRET);
        }
        tokenParams.append("refresh_token", refreshToken);
        tokenParams.append("grant_type", "refresh_token");

        const response = await fetch("https://oauth2.googleapis.com/token", {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded" },
            body: tokenParams,
        });

        if (!response.ok) {
            const errorData = await response.json().catch(() => ({}));
            throw new Error(`Google token refresh failed: ${errorData.error_description || response.statusText}`);
        }

        const tokens = await response.json();
        return {
            access_token: tokens.access_token,
            expires_in: tokens.expires_in || 3600,
        };
    }

    async refreshMicrosoftToken(refreshToken: string): Promise<{ access_token: string; expires_in: number }> {
        this.assertMicrosoftConfig();
        const tokenParams = new URLSearchParams();
        tokenParams.append("client_id", MICROSOFT_CLIENT_ID);
        tokenParams.append("refresh_token", refreshToken);
        tokenParams.append("grant_type", "refresh_token");
        tokenParams.append("scope", "offline_access openid email profile https://outlook.office.com/IMAP.AccessAsUser.All https://outlook.office.com/SMTP.Send");

        const response = await fetch("https://login.microsoftonline.com/common/oauth2/v2.0/token", {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded" },
            body: tokenParams,
        });

        if (!response.ok) {
            const errorData = await response.json().catch(() => ({}));
            throw new Error(`Microsoft token refresh failed: ${errorData.error_description || response.statusText}`);
        }

        const tokens = await response.json();
        return {
            access_token: tokens.access_token,
            expires_in: tokens.expires_in || 3600,
        };
    }

    async startMicrosoftAuth(): Promise<any> {
        this.assertMicrosoftConfig();
        return this.startOAuthFlow({
            authorizeUrl: "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            tokenUrl: "https://login.microsoftonline.com/common/oauth2/v2.0/token",
            clientId: MICROSOFT_CLIENT_ID,
            clientSecret: MICROSOFT_CLIENT_SECRET,
            redirectUri: MICROSOFT_REDIRECT_URI,
            scope: [
                "offline_access",
                "openid",
                "email",
                "profile",
                "https://outlook.office.com/IMAP.AccessAsUser.All",
                "https://outlook.office.com/SMTP.Send",
            ],
            // Decode id_token for stable identity fields.
            // Photo fetch is best-effort with available access token.
            userInfoFromTokens: async (tokens: any) => {
                const payload = this.decodeJwtPayload(tokens?.id_token);
                const email =
                    payload?.preferred_username ||
                    payload?.email ||
                    payload?.upn ||
                    payload?.unique_name;
                if (!email) throw new Error("Microsoft user email not found in id_token");
                let picture = payload?.picture as string | undefined;
                if (!picture && tokens?.access_token) {
                    picture = await this.fetchMicrosoftProfilePicture(tokens.access_token);
                }
                return {
                    email,
                    name: payload?.name,
                    picture,
                };
            },
            pkce: true,
            publicClient: true,
        });
    }

    private decodeJwtPayload(token: string) {
        if (!token) throw new Error("Missing id_token");
        const parts = token.split(".");
        if (parts.length < 2) throw new Error("Invalid id_token");

        const base64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
        const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, "=");
        const json = Buffer.from(padded, "base64").toString("utf8");
        return JSON.parse(json);
    }

    async handleOAuthCallback(callbackUrl: string) {
        if (!this.pendingOAuth) return;
        try {
            const parsed = url.parse(callbackUrl);
            const query = querystring.parse(parsed.query || "");
            const code = query.code as string;
            const state = query.state as string;
            if (!code) {
                throw new Error("No code found");
            }
            const result = await this.exchangeCodeForTokens(this.pendingOAuth.params, code, state);
            this.pendingOAuth.resolve(result);
        } catch (error) {
            this.pendingOAuth.reject(error);
        } finally {
            if (this.pendingOAuth?.timeoutId) {
                clearTimeout(this.pendingOAuth.timeoutId);
            }
            this.pendingOAuth = null;
        }
    }

    private async startOAuthFlow(params: OAuthParams): Promise<any> {
        this.closeServer();

        const redirect = new URL(params.redirectUri);
        const redirectPath = redirect.pathname;
        const redirectPort = Number(redirect.port) || 80;
        const pkceState = params.pkce ? crypto.randomBytes(16).toString("hex") : "";
        const codeVerifier = params.pkce
            ? crypto.randomBytes(32).toString("base64url")
            : "";
        const codeChallenge = params.pkce
            ? crypto.createHash("sha256").update(codeVerifier).digest("base64url")
            : "";

        if (params.pkce) {
            this.pkceStore.set(pkceState, codeVerifier);
        }

        const authorizeUrl = new URL(params.authorizeUrl);
        authorizeUrl.searchParams.set("client_id", params.clientId);
        authorizeUrl.searchParams.set("response_type", "code");
        authorizeUrl.searchParams.set("redirect_uri", params.redirectUri);
        authorizeUrl.searchParams.set("scope", params.scope.join(" "));
        if (params.responseMode) {
            authorizeUrl.searchParams.set("response_mode", params.responseMode);
        }
        if (params.authQuery) {
            for (const [key, value] of Object.entries(params.authQuery)) {
                authorizeUrl.searchParams.set(key, value);
            }
        }
        if (params.pkce) {
            authorizeUrl.searchParams.set("code_challenge", codeChallenge);
            authorizeUrl.searchParams.set("code_challenge_method", "S256");
            authorizeUrl.searchParams.set("state", pkceState);
        }

        if (redirect.protocol !== "http:" && redirect.protocol !== "https:") {
            return new Promise((resolve, reject) => {
                const timeoutId = setTimeout(() => {
                    if (this.pendingOAuth) {
                        this.pendingOAuth.reject(new Error("OAuth timeout"));
                        this.pendingOAuth = null;
                    }
                }, 120000);
                this.pendingOAuth = { params, resolve, reject, timeoutId };
                shell
                    .openExternal(authorizeUrl.toString())
                    .then(() => undefined)
                    .catch((err) => {
                        if (this.pendingOAuth?.timeoutId) {
                            clearTimeout(this.pendingOAuth.timeoutId);
                        }
                        this.pendingOAuth = null;
                        reject(err);
                    });
            });
        }

        return new Promise((resolve, reject) => {
            const requestHandler = async (req: http.IncomingMessage, res: http.ServerResponse) => {
                try {
                    if (req.url && req.url.startsWith(redirectPath)) {
                        const parsedUrl = url.parse(req.url);
                        const query = querystring.parse(parsedUrl.query || "");
                        const code = query.code as string;
                        const errorParam = query.error as string;
                        const errorDescription = query.error_description as string;
                        const state = query.state as string;

                        if (errorParam) {
                            throw new Error(
                                errorDescription
                                    ? decodeURIComponent(errorDescription)
                                    : errorParam
                            );
                        }

                        if (!code) {
                            throw new Error("No code found");
                        }

                        const result = await this.exchangeCodeForTokens(params, code, state);

                        res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
                        res.end("<h1>Giriş Başarılı!</h1><p>Bu pencereyi kapatıp uygulamaya dönebilirsiniz.</p><script>window.close()</script>");

                        this.closeServer();
                        resolve(result);
                    }
                } catch (error) {
                    res.writeHead(500);
                    res.end("Authentication failed");
                    this.closeServer();
                    reject(error);
                }
            };

            if (redirect.protocol === "https:") {
                try {
                    const httpsOptions = this.getHttpsOptions();
                    this.server = https.createServer(httpsOptions, requestHandler as any);
                } catch (error) {
                    reject(error);
                    return;
                }
            } else {
                this.server = http.createServer(requestHandler);
            }

            this.server.listen(redirectPort, () => {
                shell.openExternal(authorizeUrl.toString());
            });

            this.server.on("error", (e) => {
                this.closeServer();
                reject(e);
            });
        });
    }

    private getHttpsOptions() {
        const keyPath = process.env.OAUTH_HTTPS_KEY_PATH || path.resolve("main/ssl/oauth.key");
        const certPath = process.env.OAUTH_HTTPS_CERT_PATH || path.resolve("main/ssl/oauth.crt");

        if (!fs.existsSync(keyPath) || !fs.existsSync(certPath)) {
            throw new Error(
                `HTTPS key/cert bulunamadı. key=${keyPath} cert=${certPath}`
            );
        }

        return {
            key: fs.readFileSync(keyPath),
            cert: fs.readFileSync(certPath),
        };
    }

    private async exchangeCodeForTokens(params: OAuthParams, code: string, state?: string) {
        if (params.pkce) {
            if (!state || !this.pkceStore.has(state)) {
                throw new Error("Invalid PKCE state");
            }
        }

        const tokenParams = new URLSearchParams();
        tokenParams.append("client_id", params.clientId);
        if (!params.publicClient) {
            tokenParams.append("client_secret", params.clientSecret);
        }
        tokenParams.append("grant_type", "authorization_code");
        tokenParams.append("code", code);
        tokenParams.append("redirect_uri", params.redirectUri);
        tokenParams.append("scope", params.scope.join(" "));
        if (params.pkce) {
            const verifier = state ? this.pkceStore.get(state) : undefined;
            if (verifier && state) {
                tokenParams.append("code_verifier", verifier);
                this.pkceStore.delete(state);
            }
        }

        const tokenHeaders: Record<string, string> = {
            "Content-Type": "application/x-www-form-urlencoded",
        };

        if (params.useBasicAuth && !params.publicClient) {
            const basic = Buffer.from(`${params.clientId}:${params.clientSecret}`).toString("base64");
            tokenHeaders.Authorization = `Basic ${basic}`;
        }

        const tokenResponse = await fetch(params.tokenUrl, {
            method: "POST",
            headers: tokenHeaders,
            body: tokenParams,
        });

        if (!tokenResponse.ok) {
            throw new Error("Token exchange failed");
        }

        const tokens = await tokenResponse.json();

        const user = params.userInfoFromTokens
            ? await params.userInfoFromTokens(tokens)
            : await (async () => {
                if (!params.userInfoUrl || !params.userInfoMapper) {
                    throw new Error("Missing user info configuration");
                }
                const userInfoResponse = await fetch(params.userInfoUrl, {
                    headers: {
                        Authorization: `Bearer ${tokens.access_token}`,
                    },
                });

                const userInfoRaw = await userInfoResponse.json();
                return params.userInfoMapper(userInfoRaw);
            })();

        return { tokens, user };
    }

    private async fetchMicrosoftProfilePicture(accessToken: string): Promise<string | undefined> {
        const endpoints = [
            "https://graph.microsoft.com/v1.0/me/photo/$value",
            "https://outlook.office.com/api/v2.0/me/photo/$value",
        ];

        for (const endpoint of endpoints) {
            try {
                const response = await fetch(endpoint, {
                    headers: { Authorization: `Bearer ${accessToken}` },
                });
                if (!response.ok) continue;

                const contentType = response.headers.get("content-type") || "image/jpeg";
                const imageBuffer = Buffer.from(await response.arrayBuffer());
                return `data:${contentType};base64,${imageBuffer.toString("base64")}`;
            } catch {
                // Best effort only; avatar is optional.
            }
        }

        return undefined;
    }

    private closeServer() {
        if (this.server) {
            this.server.close();
            this.server = null;
        }
    }
}

type OAuthParams = {
    authorizeUrl: string;
    tokenUrl: string;
    clientId: string;
    clientSecret: string;
    redirectUri: string;
    scope: string[];
    userInfoUrl?: string;
    userInfoMapper?: (data: any) => OAuthUserInfo;
    userInfoFromTokens?: (tokens: any) => Promise<OAuthUserInfo> | OAuthUserInfo;
    useBasicAuth?: boolean;
    pkce?: boolean;
    publicClient?: boolean;
    responseMode?: "query" | "fragment" | "form_post";
    authQuery?: Record<string, string>;
};

type OAuthUserInfo = {
    email: string;
    name?: string;
    picture?: string;
};
