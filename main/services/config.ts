import { app, safeStorage } from "electron";
import path from "path";
import fs from "fs/promises";

export interface EmailAccount {
    id: string;
    email: string;
    password?: string;
    host: string;
    port: number;
    tls: boolean;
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
    name?: string;
    avatar?: string;
    color?: string;
    isActive: boolean;
    type?: 'imap' | 'google' | 'microsoft' | 'yahoo';
    accessToken?: string;
    refreshToken?: string;
}

export interface AppConfig {
    accounts: EmailAccount[];
    activeAccountId: string | null;
    settings: {
        theme: 'light' | 'dark' | 'system';
        language: string;
        notifications: boolean;
        autoSync: boolean;
        syncInterval: number;
    };
}

const defaultConfig: AppConfig = {
    accounts: [],
    activeAccountId: null,
    settings: {
        theme: 'system',
        language: 'tr',
        notifications: true,
        autoSync: true,
        syncInterval: 5, // minutes
    },
};

export class ConfigService {
    private configPath: string;
    private encryptionAvailable: boolean;
    private static readonly SECRET_PREFIX = "enc:";

    constructor() {
        this.configPath = path.join(app.getPath("userData"), "config.json");
        try {
            this.encryptionAvailable = safeStorage.isEncryptionAvailable();
        } catch {
            this.encryptionAvailable = false;
        }
    }

    private decryptSecret(value?: string) {
        if (!value) return value;
        if (!value.startsWith(ConfigService.SECRET_PREFIX)) return value;
        if (!this.encryptionAvailable) {
            console.warn("Safe storage encryption is not available; cannot decrypt stored secrets.");
            return undefined;
        }

        try {
            const encrypted = Buffer.from(value.slice(ConfigService.SECRET_PREFIX.length), "base64");
            return safeStorage.decryptString(encrypted);
        } catch (error) {
            console.warn("Failed to decrypt a stored secret; treating it as missing.", error);
            return undefined;
        }
    }

    private encryptSecret(value?: string) {
        if (!value) return value;
        if (value.startsWith(ConfigService.SECRET_PREFIX)) return value;
        if (!this.encryptionAvailable) {
            return value;
        }

        const encrypted = safeStorage.encryptString(value);
        return `${ConfigService.SECRET_PREFIX}${encrypted.toString("base64")}`;
    }

    private fromDiskAccount(account: EmailAccount): EmailAccount {
        return {
            ...account,
            password: this.decryptSecret(account.password),
            accessToken: this.decryptSecret(account.accessToken),
            refreshToken: this.decryptSecret(account.refreshToken),
        };
    }

    private toDiskAccount(account: EmailAccount): EmailAccount {
        return {
            ...account,
            password: this.encryptSecret(account.password),
            accessToken: this.encryptSecret(account.accessToken),
            refreshToken: this.encryptSecret(account.refreshToken),
        };
    }

    private configNeedsSecretMigration(rawConfig: AppConfig) {
        if (!this.encryptionAvailable) return false;
        return (rawConfig.accounts || []).some((account) => {
            const secrets = [account.password, account.accessToken, account.refreshToken].filter(Boolean) as string[];
            return secrets.some((s) => !s.startsWith(ConfigService.SECRET_PREFIX));
        });
    }

    private async ensureConfig(): Promise<AppConfig> {
        try {
            const data = await fs.readFile(this.configPath, "utf-8");
            const raw = JSON.parse(data) as AppConfig;

            const merged: AppConfig = {
                ...defaultConfig,
                ...raw,
                settings: { ...defaultConfig.settings, ...(raw as any).settings },
                accounts: Array.isArray(raw.accounts)
                    ? raw.accounts.map((a) => this.fromDiskAccount(a))
                    : [],
            };

            // One-time migration: encrypt any plaintext secrets at rest.
            if (this.configNeedsSecretMigration(raw)) {
                try {
                    await this.saveConfig(merged);
                } catch (error) {
                    console.warn("Config secret migration failed; continuing with in-memory config.", error);
                }
            }

            return merged;
        } catch (error) {
            return { ...defaultConfig };
        }
    }

    async saveConfig(config: AppConfig) {
        try {
            const onDisk: AppConfig = {
                ...config,
                settings: { ...defaultConfig.settings, ...config.settings },
                accounts: (config.accounts || []).map((a) => this.toDiskAccount(a)),
            };

            await fs.writeFile(this.configPath, JSON.stringify(onDisk, null, 2), { mode: 0o600 });
        } catch (error) {
            console.error("Failed to save config:", error);
            throw error;
        }
    }

    async getConfig(): Promise<AppConfig> {
        return await this.ensureConfig();
    }

    // Account management
    async addAccount(account: Omit<EmailAccount, 'id'>): Promise<EmailAccount> {
        const config = await this.ensureConfig();
        const newAccount: EmailAccount = {
            ...account,
            id: `account_${Date.now()}_${Math.random().toString(36).substr(2, 9)}`,
        };
        config.accounts.push(newAccount);

        // If this is the first account, make it active
        if (!config.activeAccountId) {
            config.activeAccountId = newAccount.id;
        }

        await this.saveConfig(config);
        return newAccount;
    }

    async updateAccount(id: string, updates: Partial<EmailAccount>): Promise<EmailAccount | null> {
        const config = await this.ensureConfig();
        const index = config.accounts.findIndex(a => a.id === id);
        if (index === -1) return null;

        config.accounts[index] = { ...config.accounts[index], ...updates };
        await this.saveConfig(config);
        return config.accounts[index];
    }

    async deleteAccount(id: string): Promise<boolean> {
        const config = await this.ensureConfig();
        const index = config.accounts.findIndex(a => a.id === id);
        if (index === -1) return false;

        config.accounts.splice(index, 1);

        // If deleted account was active, set another account as active
        if (config.activeAccountId === id) {
            config.activeAccountId = config.accounts.length > 0 ? config.accounts[0].id : null;
        }

        await this.saveConfig(config);
        return true;
    }

    async getAccounts(): Promise<EmailAccount[]> {
        const config = await this.ensureConfig();
        return config.accounts;
    }

    async getAccount(id: string): Promise<EmailAccount | null> {
        const config = await this.ensureConfig();
        return config.accounts.find(a => a.id === id) || null;
    }

    async getActiveAccount(): Promise<EmailAccount | null> {
        const config = await this.ensureConfig();
        if (!config.activeAccountId) return null;
        return config.accounts.find(a => a.id === config.activeAccountId) || null;
    }

    async setActiveAccount(id: string): Promise<boolean> {
        const config = await this.ensureConfig();
        const account = config.accounts.find(a => a.id === id);
        if (!account) return false;

        config.activeAccountId = id;
        await this.saveConfig(config);
        return true;
    }

    async getAccountByEmail(email: string): Promise<EmailAccount | null> {
        const config = await this.ensureConfig();
        return config.accounts.find(a => a.email === email) || null;
    }

    // Settings
    async updateSettings(settings: Partial<AppConfig['settings']>): Promise<AppConfig['settings']> {
        const config = await this.ensureConfig();
        config.settings = { ...config.settings, ...settings };
        await this.saveConfig(config);
        return config.settings;
    }

    async getSettings(): Promise<AppConfig['settings']> {
        const config = await this.ensureConfig();
        return config.settings;
    }
}
