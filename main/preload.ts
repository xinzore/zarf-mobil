import { contextBridge, ipcRenderer } from "electron";

contextBridge.exposeInMainWorld("electron", {
    // Email fetching
    fetchEmails: (config: any, options?: any) => ipcRenderer.invoke("email:fetch", config, options),
    syncEmails: (config: any) => ipcRenderer.invoke("email:sync", config),
    fetchEmailBatch: (config: any, start: number, limit: number) => ipcRenderer.invoke("email:fetch-batch", config, start, limit),
    fetchPopEmails: (config: any, options?: any) => ipcRenderer.invoke("email:fetch-pop", config, options),

    // Local email operations
    fetchLocalEmails: (accountEmail?: string, folder?: string, limit?: number, skip?: number) =>
        ipcRenderer.invoke("email:list-local", accountEmail, folder, limit, skip),
    markEmailAsRead: (id: string, accountEmail?: string) => ipcRenderer.invoke("email:mark-read", id, accountEmail),
    toggleStar: (id: string, accountEmail?: string) => ipcRenderer.invoke("email:toggle-star", id, accountEmail),
    moveToFolder: (id: string, folder: string, accountEmail?: string) => ipcRenderer.invoke("email:move-folder", id, folder, accountEmail),
    deleteEmail: (id: string, accountEmail?: string) => ipcRenderer.invoke("email:delete", id, accountEmail),

    // Config
    saveConfig: (config: any) => ipcRenderer.invoke("config:save", config),
    getConfig: () => ipcRenderer.invoke("config:get"),

    // Account management
    addAccount: (account: any) => ipcRenderer.invoke("account:add", account),
    updateAccount: (id: string, updates: any) => ipcRenderer.invoke("account:update", id, updates),
    deleteAccount: (id: string) => ipcRenderer.invoke("account:delete", id),
    getAccounts: () => ipcRenderer.invoke("account:get-all"),
    getAccount: (id: string) => ipcRenderer.invoke("account:get", id),
    getActiveAccount: () => ipcRenderer.invoke("account:get-active"),
    setActiveAccount: (id: string) => ipcRenderer.invoke("account:set-active", id),

    // Settings
    updateSettings: (settings: any) => ipcRenderer.invoke("settings:update", settings),
    getSettings: () => ipcRenderer.invoke("settings:get"),

    // Email sending
    sendEmail: (config: any, mailOptions: any) => ipcRenderer.invoke("email:send", { config, mailOptions }),

    // Sync state
    getSyncState: (accountEmail: string) => ipcRenderer.invoke("sync:get-state", accountEmail),
    getAllSyncStates: () => ipcRenderer.invoke("sync:get-all-states"),

    // Search and filter
    searchEmails: (query: string, accountEmail?: string, limit?: number) =>
        ipcRenderer.invoke("email:search", query, accountEmail, limit),
    filterEmails: (filters: any, limit?: number, skip?: number) =>
        ipcRenderer.invoke("email:filter", filters, limit, skip),

    // Auth
    startGoogleAuth: () => ipcRenderer.invoke("auth:google"),
    startMicrosoftAuth: () => ipcRenderer.invoke("auth:microsoft"),
    refreshGoogleToken: (accountEmail?: string) => ipcRenderer.invoke("auth:refresh-google", accountEmail),
    refreshMicrosoftToken: (accountEmail?: string) => ipcRenderer.invoke("auth:refresh-microsoft", accountEmail),

    // Background sync and notifications
    triggerSync: () => ipcRenderer.invoke("sync:trigger"),
    getUnreadCount: (accountEmail?: string) => ipcRenderer.invoke("email:get-unread-count", accountEmail),

    // Badge update listener
    onBadgeUpdate: (callback: (count: number) => void) => {
        ipcRenderer.on("badge:update", (_, count) => callback(count));
    },
});
