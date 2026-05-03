class SuperBizChatQuickApp {
    constructor() {
        const pageOrigin =
            typeof window !== "undefined" &&
            window.location?.protocol &&
            window.location.protocol !== "file:" &&
            window.location.host
                ? window.location.origin
                : null;
        this.apiBaseUrl = pageOrigin ? `${pageOrigin}/api` : "http://localhost:9900/api";
        this.rootBaseUrl = pageOrigin || "http://localhost:9900";
        this.storageKey = "superbiz_chat_sessions";
        this.sessionId = this.createSessionId();
        this.isBusy = false;
        this.currentMode = "quick";
        this.currentMessages = [];
        this.sessionHistories = this.loadHistories();

        this.messagesEl = document.getElementById("messages");
        this.statusTextEl = document.getElementById("statusText");
        this.sessionIdEl = document.getElementById("sessionId");
        this.formEl = document.getElementById("chatForm");
        this.inputEl = document.getElementById("questionInput");
        this.sendBtn = document.getElementById("sendBtn");
        this.newSessionBtn = document.getElementById("newSessionBtn");
        this.modeSelect = document.getElementById("modeSelect");
        this.uploadBtn = document.getElementById("uploadBtn");
        this.fileInput = document.getElementById("fileInput");
        this.historyDropdown = document.getElementById("historyDropdown");
        this.historyMenuBtn = document.getElementById("historyMenuBtn");
        this.historyPanel = document.getElementById("historyPanel");
        this.historyMenuBadge = document.getElementById("historyMenuBadge");
        this.historyListEl = document.getElementById("historyList");
        this.historyPanelOpen = false;

        /* 捕获阶段：在按钮/面板自身 click 之前判断「点击在外部」，避免与收起逻辑冲突 */
        this._onDocumentPointerDownHistory = (event) => {
            if (!this.historyPanelOpen) {
                return;
            }
            if (this.historyDropdown?.contains(event.target)) {
                return;
            }
            this.closeHistoryMenu();
        };
        this._onEscapeHistory = (event) => {
            if (event.key === "Escape") {
                this.closeHistoryMenu();
            }
        };

        this.knowledgeListEl = document.getElementById("knowledgeList");
        this.knowledgeStatusEl = document.getElementById("knowledgeStatus");
        this.knowledgeRefreshBtn = document.getElementById("knowledgeRefreshBtn");

        this.renderSessionId();
        this.renderEmptyState();
        this.renderHistoryList();
        this.bindEvents();
        this.refreshKnowledgeFiles();
    }

    bindEvents() {
        this.formEl.addEventListener("submit", (event) => {
            event.preventDefault();
            this.sendMessage();
        });

        this.inputEl.addEventListener("keydown", (event) => {
            if (event.key === "Enter" && !event.shiftKey) {
                event.preventDefault();
                this.sendMessage();
            }
        });

        this.inputEl.addEventListener("input", () => this.autoResizeInput());

        this.newSessionBtn.addEventListener("click", () => this.resetSession());

        this.modeSelect.addEventListener("change", (event) => {
            this.currentMode = event.target.value;
            this.setStatus(
                this.currentMode === "stream" ? "已切换为流式输出" : "已切换为标准回复"
            );
        });

        this.uploadBtn.addEventListener("click", () => {
            if (!this.isBusy) {
                this.fileInput.click();
            }
        });

        this.fileInput.addEventListener("change", (event) => {
            const file = event.target.files?.[0];
            if (file) {
                this.uploadFile(file);
            }
            event.target.value = "";
        });

        this.knowledgeRefreshBtn?.addEventListener("click", () => {
            this.refreshKnowledgeFiles();
        });

        this.historyMenuBtn?.addEventListener("click", (event) => {
            event.stopPropagation();
            this.toggleHistoryMenu();
        });
        document.addEventListener("pointerdown", this._onDocumentPointerDownHistory, true);
        document.addEventListener("keydown", this._onEscapeHistory);
    }

    updateHistoryBadge() {
        if (this.historyMenuBadge) {
            this.historyMenuBadge.textContent = String(this.sessionHistories.length);
        }
    }

    openHistoryMenu() {
        if (!this.historyPanel || !this.historyMenuBtn) {
            return;
        }
        this.historyPanel.hidden = false;
        this.historyDropdown?.classList.add("is-open");
        this.historyMenuBtn.setAttribute("aria-expanded", "true");
        this.historyPanelOpen = true;
    }

    closeHistoryMenu() {
        if (!this.historyPanel || !this.historyMenuBtn) {
            return;
        }
        this.historyPanel.hidden = true;
        this.historyDropdown?.classList.remove("is-open");
        this.historyMenuBtn.setAttribute("aria-expanded", "false");
        this.historyPanelOpen = false;
    }

    toggleHistoryMenu() {
        if (this.historyPanelOpen) {
            this.closeHistoryMenu();
        } else {
            this.openHistoryMenu();
        }
    }

    autoResizeInput() {
        this.inputEl.style.height = "auto";
        this.inputEl.style.height = `${Math.min(this.inputEl.scrollHeight, 180)}px`;
    }

    createSessionId() {
        return `session_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
    }

    renderSessionId() {
        this.sessionIdEl.textContent = this.sessionId;
    }

    renderEmptyState() {
        this.messagesEl.innerHTML = `
            <div class="empty-state">
                <p>在下方输入问题，即可开始对话</p>
            </div>
        `;
    }

    resetSession() {
        if (this.isBusy) {
            return;
        }
        this.persistCurrentSession();
        this.sessionId = this.createSessionId();
        this.currentMessages = [];
        this.renderSessionId();
        this.renderEmptyState();
        this.renderHistoryList();
        this.closeHistoryMenu();
        this.setStatus("已创建新会话");
        this.inputEl.focus();
    }

    setStatus(text, isError = false) {
        this.statusTextEl.textContent = text;
        this.statusTextEl.classList.toggle("error", isError);
    }

    setBusyState(busy) {
        this.isBusy = busy;
        this.sendBtn.disabled = busy;
        this.inputEl.disabled = busy;
        this.newSessionBtn.disabled = busy;
        this.modeSelect.disabled = busy;
        this.uploadBtn.disabled = busy;
        this.knowledgeRefreshBtn?.toggleAttribute("disabled", busy);
        if (this.historyMenuBtn) {
            this.historyMenuBtn.disabled = busy;
        }
        if (busy) {
            this.closeHistoryMenu();
        }
    }

    addMessage(role, text, loading = false, saveToCurrent = true) {
        if (this.messagesEl.querySelector(".empty-state")) {
            this.messagesEl.innerHTML = "";
        }

        const messageEl = document.createElement("div");
        messageEl.className = `message ${role}`;

        const bubble = document.createElement("div");
        bubble.className = `bubble${loading ? " loading" : ""}`;
        bubble.textContent = text;

        messageEl.appendChild(bubble);
        this.messagesEl.appendChild(messageEl);
        this.scrollToBottom();

        if (saveToCurrent) {
            this.currentMessages.push({
                role,
                text,
                time: Date.now()
            });
        }

        return { messageEl, bubble };
    }

    scrollToBottom() {
        this.messagesEl.scrollTop = this.messagesEl.scrollHeight;
    }

    async sendMessage() {
        const question = this.inputEl.value.trim();
        if (!question || this.isBusy) {
            return;
        }

        this.addMessage("user", question, false, true);
        this.inputEl.value = "";
        this.autoResizeInput();

        this.setBusyState(true);
        this.setStatus("请求中...");

        const loadingRef = this.addMessage("assistant", "思考中...", true);

        try {
            if (this.currentMode === "stream") {
                await this.sendStreamMessage(question, loadingRef);
            } else {
                await this.sendQuickMessage(question, loadingRef);
            }
        } catch (error) {
            loadingRef.bubble.classList.remove("loading");
            loadingRef.bubble.textContent = `请求失败：${error.message}`;
            this.currentMessages.push({
                role: "assistant",
                text: `请求失败：${error.message}`,
                time: Date.now()
            });
            this.setStatus(`失败：${error.message}`, true);
        } finally {
            this.persistCurrentSession();
            this.renderHistoryList();
            this.setBusyState(false);
            this.inputEl.focus();
            this.scrollToBottom();
        }
    }

    async sendQuickMessage(question, loadingRef) {
        const response = await fetch(`${this.apiBaseUrl}/chat`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
                Id: this.sessionId,
                Question: question
            })
        });

        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }

        const payload = await response.json();
        const answer = this.extractAnswer(payload);

        loadingRef.bubble.classList.remove("loading");
        loadingRef.bubble.textContent = answer;
        this.currentMessages.push({
            role: "assistant",
            text: answer,
            time: Date.now()
        });
        this.setStatus("完成");
    }

    async sendStreamMessage(question, loadingRef) {
        const response = await fetch(`${this.apiBaseUrl}/chat_stream`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
                Id: this.sessionId,
                Question: question
            })
        });

        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }

        const reader = response.body.getReader();
        const decoder = new TextDecoder();
        let buffer = "";
        let fullText = "";
        let doneReceived = false;

        loadingRef.bubble.classList.remove("loading");
        loadingRef.bubble.textContent = "";

        while (true) {
            const { done, value } = await reader.read();
            if (done) {
                break;
            }

            buffer += decoder.decode(value, { stream: true });
            const lines = buffer.split("\n");
            buffer = lines.pop() || "";

            for (const rawLine of lines) {
                const line = rawLine.trim();
                if (!line || !line.startsWith("data:")) {
                    continue;
                }

                const dataText = line.slice(5).trim();
                if (!dataText) {
                    continue;
                }

                let message;
                try {
                    message = JSON.parse(dataText);
                } catch {
                    continue;
                }

                if (message.type === "content") {
                    fullText += message.data || "";
                    loadingRef.bubble.textContent = fullText || "";
                    this.scrollToBottom();
                } else if (message.type === "error") {
                    throw new Error(message.data || "流式接口返回错误");
                } else if (message.type === "done") {
                    doneReceived = true;
                }
            }
        }

        if (!doneReceived && !fullText) {
            throw new Error("流式响应为空");
        }

        loadingRef.bubble.textContent = fullText || "（空回复）";
        this.currentMessages.push({
            role: "assistant",
            text: fullText || "（空回复）",
            time: Date.now()
        });
        this.setStatus("流式回复完成");
    }

    async uploadFile(file) {
        if (this.isBusy) {
            return;
        }

        const fileName = file.name.toLowerCase();
        if (!fileName.endsWith(".txt") && !fileName.endsWith(".md")) {
            this.setStatus("仅支持 .txt / .md 文件", true);
            return;
        }

        this.setBusyState(true);
        this.setStatus(`上传中：${file.name}`);

        try {
            const formData = new FormData();
            formData.append("file", file);

            const response = await fetch(`${this.apiBaseUrl}/upload`, {
                method: "POST",
                body: formData
            });

            const contentType = response.headers.get("content-type") || "";
            const isJson = contentType.includes("application/json");
            const payload = isJson ? await response.json() : await response.text();

            if (!response.ok) {
                const message = typeof payload === "string"
                    ? payload
                    : payload?.message || `HTTP ${response.status}`;
                throw new Error(message);
            }

            if (typeof payload === "object" && Number(payload.code) !== 200) {
                throw new Error(payload.message || "上传失败");
            }

            const uploadedName = payload?.data?.fileName || file.name;
            this.addMessage("assistant", `「${uploadedName}」已上传，正在加入知识库，稍后可在左侧列表中查看。`, false, true);
            this.setStatus(`上传成功：${uploadedName}`);
            await this.refreshKnowledgeFiles();
        } catch (error) {
            this.addMessage("assistant", `文件上传失败：${error.message}`, false, true);
            this.setStatus(`上传失败：${error.message}`, true);
        } finally {
            this.persistCurrentSession();
            this.renderHistoryList();
            this.setBusyState(false);
        }
    }

    loadHistories() {
        try {
            const raw = localStorage.getItem(this.storageKey);
            const parsed = raw ? JSON.parse(raw) : [];
            return Array.isArray(parsed) ? parsed : [];
        } catch {
            return [];
        }
    }

    saveHistories() {
        localStorage.setItem(this.storageKey, JSON.stringify(this.sessionHistories.slice(0, 50)));
    }

    buildSessionTitle(messages) {
        const firstUser = messages.find((msg) => msg.role === "user");
        if (!firstUser || !firstUser.text) {
            return "新会话";
        }
        const text = firstUser.text.trim();
        return text.length > 24 ? `${text.slice(0, 24)}…` : text;
    }

    /** 下拉列表中的副标题：最近一条消息摘要 */
    buildSessionSnippet(session) {
        const msgs = session.messages || [];
        if (!msgs.length) {
            return "";
        }
        const last = msgs[msgs.length - 1];
        const raw = (last.text || "").trim().replace(/\s+/g, " ");
        if (!raw) {
            return `${msgs.length} 条消息`;
        }
        const prefix = last.role === "user" ? "你" : "助手";
        const max = 44;
        const excerpt = raw.length > max ? `${raw.slice(0, max)}…` : raw;
        return `${prefix}：${excerpt}`;
    }

    persistCurrentSession() {
        if (!this.currentMessages.length) {
            return;
        }

        const index = this.sessionHistories.findIndex((item) => item.id === this.sessionId);
        const session = {
            id: this.sessionId,
            title: this.buildSessionTitle(this.currentMessages),
            updatedAt: Date.now(),
            messages: [...this.currentMessages]
        };

        if (index >= 0) {
            this.sessionHistories[index] = session;
        } else {
            this.sessionHistories.unshift(session);
        }

        this.sessionHistories.sort((a, b) => b.updatedAt - a.updatedAt);
        this.saveHistories();
    }

    renderHistoryList() {
        if (!this.historyListEl) {
            return;
        }

        this.historyListEl.innerHTML = "";
        if (!this.sessionHistories.length) {
            const empty = document.createElement("div");
            empty.className = "history-panel-empty";
            empty.textContent = "还没有历史会话，发送一条消息后会自动保存到这里。";
            this.historyListEl.appendChild(empty);
            this.updateHistoryBadge();
            return;
        }

        this.sessionHistories.forEach((session) => {
            const item = document.createElement("button");
            item.type = "button";
            item.className = `history-item${session.id === this.sessionId ? " active" : ""}`;
            item.setAttribute("role", "menuitem");
            const snippet = this.buildSessionSnippet(session);
            const snippetHtml = snippet
                ? `<span class="history-item-snippet">${this.escapeHtml(snippet)}</span>`
                : "";
            item.innerHTML = `
                <span class="history-item-title">${this.escapeHtml(session.title || "新会话")}</span>
                ${snippetHtml}
                <span class="history-item-time">${this.escapeHtml(new Date(session.updatedAt).toLocaleString())}</span>
            `;
            item.addEventListener("click", () => this.switchSession(session.id));
            this.historyListEl.appendChild(item);
        });
        this.updateHistoryBadge();
    }

    switchSession(sessionId) {
        if (this.isBusy) {
            return;
        }
        if (sessionId === this.sessionId) {
            this.closeHistoryMenu();
            return;
        }

        this.persistCurrentSession();

        const target = this.sessionHistories.find((item) => item.id === sessionId);
        if (!target) {
            return;
        }

        this.sessionId = target.id;
        this.currentMessages = Array.isArray(target.messages) ? [...target.messages] : [];
        this.renderSessionId();
        this.renderMessagesFromCurrentSession();
        this.renderHistoryList();
        this.closeHistoryMenu();
        this.setStatus(`已切换到「${target.title || "该会话"}」`);
    }

    renderMessagesFromCurrentSession() {
        this.messagesEl.innerHTML = "";
        if (!this.currentMessages.length) {
            this.renderEmptyState();
            return;
        }

        this.currentMessages.forEach((msg) => {
            this.addMessage(msg.role, msg.text, false, false);
        });
    }

    escapeHtml(text) {
        return String(text)
            .replaceAll("&", "&amp;")
            .replaceAll("<", "&lt;")
            .replaceAll(">", "&gt;")
            .replaceAll("\"", "&quot;")
            .replaceAll("'", "&#39;");
    }

    /** 拉取知识库中已收录的文档列表（与左侧展示同步）。 */
    async refreshKnowledgeFiles() {
        if (!this.knowledgeListEl || !this.knowledgeStatusEl) {
            return;
        }

        const knowledgeUrl = `${this.rootBaseUrl}/milvus/indexed-documents`;
        this.knowledgeStatusEl.textContent = "正在同步文档列表…";
        this.knowledgeStatusEl.classList.remove("error");
        if (this.knowledgeRefreshBtn) {
            this.knowledgeRefreshBtn.disabled = true;
        }

        try {
            const response = await fetch(knowledgeUrl, {
                method: "GET",
                headers: { Accept: "application/json" }
            });
            const payload = await response.json().catch(() => ({}));

            if (!response.ok) {
                const msg = payload?.error || payload?.message || `HTTP ${response.status}`;
                throw new Error(msg);
            }

            if (payload.message && payload.message !== "ok") {
                throw new Error(payload.error || payload.message || "未知错误");
            }

            const documents = Array.isArray(payload.documents) ? payload.documents : [];
            const truncated = Boolean(payload.truncated);
            const scanned = typeof payload.totalRowsScanned === "number" ? payload.totalRowsScanned : documents.length;

            this.renderKnowledgeList(documents);

            let status = documents.length
                ? `已同步 ${documents.length} 个文档（共 ${scanned} 个内容片段）。`
                : "知识库中暂无文档，上传文件后将显示在这里。";
            if (truncated) {
                status += "（当前仅展示部分条目，可缩小文档数量后重试刷新）";
            }
            this.knowledgeStatusEl.textContent = status;
        } catch (error) {
            console.error("知识库列表加载失败", knowledgeUrl, error);
            this.knowledgeListEl.innerHTML = "";
            const li = document.createElement("li");
            li.className = "knowledge-empty";
            li.textContent = "暂时无法加载列表，请检查网络或稍后点击「刷新列表」重试。";
            this.knowledgeListEl.appendChild(li);

            this.knowledgeStatusEl.textContent = "";
            this.knowledgeStatusEl.classList.add("error");
            this.knowledgeStatusEl.textContent = "文档列表加载失败，请稍后重试。";
        } finally {
            if (this.knowledgeRefreshBtn) {
                this.knowledgeRefreshBtn.disabled = this.isBusy;
            }
        }
    }

    renderKnowledgeList(documents) {
        this.knowledgeListEl.innerHTML = "";

        if (!documents.length) {
            const li = document.createElement("li");
            li.className = "knowledge-empty";
            li.textContent = "暂无文档。支持上传 Markdown 或纯文本文件。";
            this.knowledgeListEl.appendChild(li);
            return;
        }

        documents.forEach((doc) => {
            const name = doc.fileName || doc.sourcePath || "未命名文档";
            const chunks = Number(doc.vectorChunks);
            const chunksLabel = Number.isFinite(chunks) ? `${chunks} 个内容片段` : "—";

            const li = document.createElement("li");
            li.className = "knowledge-item";
            li.title = doc.sourcePath || "";
            li.innerHTML = `
                <div class="knowledge-item-name">${this.escapeHtml(name)}</div>
                <div class="knowledge-item-meta">${this.escapeHtml(chunksLabel)}</div>
            `;
            this.knowledgeListEl.appendChild(li);
        });
    }

    extractAnswer(payload) {
        if (!payload || typeof payload !== "object") {
            throw new Error("响应格式异常");
        }

        if (Number(payload.code) !== 200) {
            throw new Error(payload.message || "业务请求失败");
        }

        const data = payload.data;
        if (data?.success && typeof data.answer === "string") {
            return data.answer || "（空回复）";
        }
        if (data?.errorMessage) {
            throw new Error(data.errorMessage);
        }
        if (typeof data?.answer === "string") {
            return data.answer || "（空回复）";
        }

        throw new Error("未拿到有效回复内容");
    }
}

document.addEventListener("DOMContentLoaded", () => {
    new SuperBizChatQuickApp();
});
