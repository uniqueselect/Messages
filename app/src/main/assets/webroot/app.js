var SUPPORT = {
    btc: { label: "BTC Network (Native SegWit)", address: "bc1q7r5hnwsxkz9krrekkwvs0xalapumsjca27su4j" },
    bnb: { label: "BNB Smart Chain (BEP20)", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
    polygon: { label: "Polygon Network (POL / MATIC)", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
    ethereum: { label: "Ethereum Network (ERC20)", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
    usdc: { label: "USDC · Ethereum / Polygon / BNB Chain", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
    usdt: { label: "USDT · Ethereum / Polygon / BNB Chain", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" }
};
var DEFAULT_THEME = "#FFB76B";
var snapshot = { isDefault: false, permissions: false, unread: 0, conversations: [] };
var activeThreadId = -1;
var activeAddress = "";
var toastTimer = 0;
var simInfo = { supported: false, needsPermission: false, apiLevel: 0, sims: [] };
var selectedSubscriptionId = -1;
var simPermissionRequestPending = false;
var $ = function (id) { return document.getElementById(id); };

function validHex(value) {
    var hex = (value || "").replace(/\s/g, "");
    if (hex && hex.charAt(0) !== "#") hex = "#" + hex;
    return /^#[0-9a-fA-F]{6}$/.test(hex) ? hex.toUpperCase() : null;
}

function applyTheme(value, save) {
    var hex = validHex(value);
    if (!hex) return false;
    var r = parseInt(hex.substr(1, 2), 16), g = parseInt(hex.substr(3, 2), 16), b = parseInt(hex.substr(5, 2), 16);
    var luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
    var onColor = luminance > 0.58 ? "#171922" : "#FFFFFF";
    var style = $("dynamicTheme");
    if (!style) {
        style = document.createElement("style");
        style.id = "dynamicTheme";
        document.getElementsByTagName("head")[0].appendChild(style);
    }
    style.textContent = ".accent-text,.theme-icon,.brand-icon,.footer-lock,.modal-mark,.all-btn{color:" + hex + "!important;}" +
        ".accent-fill,.send-btn,.primary-btn,.about-app-icon{background-color:" + hex + "!important;border-color:" + hex + "!important;color:" + onColor + "!important;}" +
        ".accent-outline{border-color:" + hex + "!important;color:" + hex + "!important;}" +
        ".unread-dot{background-color:" + hex + "!important;}" +
        ".compose-row textarea:focus,.reply-form textarea:focus,.input-wrap:focus-within{border-color:" + hex + "!important;}" +
        ".bubble-row.sent .bubble{border-color:rgba(" + r + "," + g + "," + b + ",.45)!important;background-color:rgba(" + r + "," + g + "," + b + ",.16)!important;}";
    $("themePreview").style.backgroundColor = hex;
    $("themeHex").value = hex;
    if (save) {
        try { localStorage.setItem("uniqueSelectMessages.theme", hex); } catch (ignored) {}
        if (window.AndroidMessages) AndroidMessages.saveThemeColor(hex);
    }
    return true;
}

function showToast(message) {
    var toast = $("toast");
    toast.textContent = message;
    toast.className = "toast show";
    window.clearTimeout(toastTimer);
    toastTimer = window.setTimeout(function () { toast.className = "toast"; }, 2300);
}

function formatWhen(timestamp) {
    var date = new Date(Number(timestamp) || 0);
    var now = new Date();
    if (date.toDateString() === now.toDateString()) {
        var hours = date.getHours(), minutes = date.getMinutes();
        var am = hours >= 12 ? "PM" : "AM";
        hours = hours % 12 || 12;
        return hours + ":" + (minutes < 10 ? "0" : "") + minutes + " " + am;
    }
    var yesterday = new Date(now.getTime() - 86400000);
    if (date.toDateString() === yesterday.toDateString()) return "Yesterday";
    return (date.getMonth() + 1) + "/" + date.getDate();
}

function formatMessageDate(timestamp) {
    var date = new Date(Number(timestamp) || 0);
    return formatWhen(timestamp) + " · " + (date.getMonth() + 1) + "/" + date.getDate();
}

function makeConversationRow(item) {
    var button = document.createElement("button");
    var unread = Number(item.unread || 0) > 0;
    button.type = "button";
    button.className = "conversation-row" + (unread ? " unread" : "");
    button.setAttribute("data-thread", String(item.threadId));
    var avatar = document.createElement("span");
    avatar.className = "avatar";
    avatar.textContent = (item.address || "?").replace(/\s/g, "").charAt(0).toUpperCase() || "?";
    var meta = document.createElement("span");
    meta.className = "conversation-meta";
    var top = document.createElement("span");
    top.className = "conversation-top";
    var name = document.createElement("span");
    name.className = "conversation-name";
    name.textContent = item.address || "Unknown sender";
    var time = document.createElement("span");
    time.className = "conversation-time";
    time.textContent = formatWhen(item.date);
    top.appendChild(name);
    top.appendChild(time);
    var preview = document.createElement("span");
    preview.className = "conversation-preview";
    preview.textContent = item.body || "No message text";
    meta.appendChild(top);
    meta.appendChild(preview);
    button.appendChild(avatar);
    button.appendChild(meta);
    if (unread) {
        var dot = document.createElement("span");
        dot.className = "unread-dot";
        button.appendChild(dot);
    }
    button.addEventListener("click", function () { openThread(Number(item.threadId), item.address || ""); });
    return button;
}

function fillConversationList(container, list, limit) {
    while (container.firstChild) container.removeChild(container.firstChild);
    if (!list || list.length === 0) {
        var empty = document.createElement("div");
        empty.className = "empty-state";
        var icon = document.createElement("div");
        icon.className = "empty-icon";
        icon.textContent = "⌑";
        var text = document.createElement("div");
        text.textContent = snapshot.isDefault ? "No SMS conversations yet. Start with Quick Compose." : "Set Messages as your default SMS app to view conversations.";
        empty.appendChild(icon);
        empty.appendChild(text);
        container.appendChild(empty);
        return;
    }
    var count = typeof limit === "number" ? Math.min(list.length, limit) : list.length;
    for (var i = 0; i < count; i++) container.appendChild(makeConversationRow(list[i]));
}

function refreshDashboard() {
    if (!window.AndroidMessages) return;
    try {
        renderSnapshot(JSON.parse(AndroidMessages.getSnapshot()));
    } catch (error) {
        renderSnapshot({ isDefault: false, permissions: false, unread: 0, conversations: [] });
    }
}

function renderSnapshot(data) {
    snapshot = data || { isDefault: false, permissions: false, unread: 0, conversations: [] };
    var list = snapshot.conversations || [];
    $("unreadCount").textContent = String(snapshot.unread || 0);
    $("conversationCount").textContent = String(list.length);
    if (!snapshot.isDefault) {
        $("deviceState").textContent = "SET DEFAULT APP TO READ SMS";
        $("btnDefault").textContent = "Set as default";
        $("btnDefault").className = "default-btn accent-outline";
        $("composeHint").textContent = "Choose Messages as your default SMS app to continue.";
    } else if (!snapshot.permissions) {
        $("deviceState").textContent = "SMS PERMISSION NEEDED";
        $("btnDefault").textContent = "Grant access";
        $("btnDefault").className = "default-btn accent-outline";
        $("composeHint").textContent = "Allow SMS access to read and send messages.";
    } else {
        $("deviceState").textContent = "LOCAL SMS · NO INTERNET";
        $("btnDefault").textContent = "Change default";
        $("btnDefault").className = "default-btn accent-outline";
        $("composeHint").textContent = "Carrier service is needed to send SMS.";
    }
    fillConversationList($("conversationList"), list, 5);
    fillConversationList($("allConversationList"), list);
}

function syncInbox() {
    if (!window.AndroidMessages) {
        showToast("Inbox sync is unavailable.");
        return;
    }
    var button = $("btnRefresh");
    button.className = "icon-btn syncing";
    try {
        renderSnapshot(JSON.parse(AndroidMessages.syncMessages()));
        refreshSimSelectors();
        if (!snapshot.isDefault) showToast("Set Messages as the default SMS app to sync the inbox.");
        else if (!snapshot.permissions) showToast("Grant SMS access to sync the inbox.");
        else showToast("SMS inbox refreshed.");
    } catch (error) {
        showToast("Couldn't refresh the SMS inbox.");
    }
    window.setTimeout(function () { button.className = "icon-btn"; }, 800);
}

function selectedSimValue() {
    var value = Number($("composeSim").value);
    return isNaN(value) || value < 0 ? -1 : value;
}

function populateSimSelect(select) {
    while (select.firstChild) select.removeChild(select.firstChild);
    var placeholder = document.createElement("option");
    placeholder.value = "-1";
    placeholder.disabled = true;
    placeholder.textContent = simInfo.needsPermission ? "SIM access needed"
        : (!simInfo.supported ? (Number(simInfo.apiLevel) < 22
            ? "SIM selection needs Android 5.1+" : "SIM selection unavailable")
            : (simInfo.sims.length ? "Choose SIM…" : "No active SIM"));
    select.appendChild(placeholder);
    if (simInfo.needsPermission) {
        var enableOption = document.createElement("option");
        enableOption.value = "permission";
        enableOption.textContent = "Allow Phone permission…";
        select.appendChild(enableOption);
    } else if (simInfo.supported && simInfo.sims.length > 0) {
        for (var i = 0; i < simInfo.sims.length; i++) {
            var sim = simInfo.sims[i];
            var option = document.createElement("option");
            option.value = String(sim.subId);
            option.textContent = sim.carrier ? sim.label + " · " + sim.carrier : sim.label;
            option.title = sim.carrier || sim.label;
            select.appendChild(option);
        }
    }
    var validChoice = false;
    for (var i = 0; i < simInfo.sims.length; i++) {
        if (Number(simInfo.sims[i].subId) === selectedSubscriptionId) validChoice = true;
    }
    if (!validChoice || simInfo.needsPermission) {
        if (selectedSubscriptionId >= 0) {
            selectedSubscriptionId = -1;
            try { localStorage.removeItem("uniqueSelectMessages.subscriptionId"); } catch (ignored) {}
            if (window.AndroidMessages) AndroidMessages.saveSelectedSubscriptionId(-1);
        }
    }
    select.value = selectedSubscriptionId >= 0 ? String(selectedSubscriptionId) : "-1";
}

function refreshSimSelectors() {
    if (!window.AndroidMessages) return;
    try {
        simInfo = JSON.parse(AndroidMessages.getSubscriptions());
        simInfo.sims = simInfo.sims || [];
    } catch (error) {
        simInfo = { supported: false, needsPermission: false, apiLevel: 0, sims: [] };
    }
    var savedSubscription = null;
    try { savedSubscription = localStorage.getItem("uniqueSelectMessages.subscriptionId"); } catch (ignored) {}
    if (savedSubscription !== null && /^\d+$/.test(savedSubscription)) {
        selectedSubscriptionId = Number(savedSubscription);
    } else if (window.AndroidMessages && AndroidMessages.getSelectedSubscriptionId) {
        selectedSubscriptionId = Number(AndroidMessages.getSelectedSubscriptionId());
    }
    populateSimSelect($("composeSim"));
    populateSimSelect($("threadSim"));
}

function onSimSelectionChanged(select) {
    if (select.value === "permission") {
        refreshSimSelectors();
        if (!simPermissionRequestPending) {
            simPermissionRequestPending = true;
            showToast("Allow Phone permission to list active SIMs.");
            AndroidMessages.requestPhoneStatePermission();
            window.setTimeout(function () { simPermissionRequestPending = false; }, 1400);
        }
        return;
    }
    var value = Number(select.value);
    if (isNaN(value) || value < 0) {
        showToast(simInfo.sims.length ? "Select an active SIM before sending." : "No active SIM is available.");
        return;
    }
    selectedSubscriptionId = value;
    try { localStorage.setItem("uniqueSelectMessages.subscriptionId", String(selectedSubscriptionId)); } catch (ignored) {}
    if (window.AndroidMessages) AndroidMessages.saveSelectedSubscriptionId(selectedSubscriptionId);
    $("composeSim").value = String(selectedSubscriptionId);
    $("threadSim").value = String(selectedSubscriptionId);
}

function openPanel(panelId) {
    var panels = document.querySelectorAll(".modal-card");
    for (var i = 0; i < panels.length; i++) panels[i].className = panels[i].className.replace(/\s?active/g, "");
    $(panelId).className += " active";
    $("overlay").className = "overlay visible" + (panelId === "threadPanel" ? " thread-open" : "");
    $("overlay").setAttribute("aria-hidden", "false");
}

function closePanels() {
    $("overlay").className = "overlay";
    $("overlay").setAttribute("aria-hidden", "true");
    var panels = document.querySelectorAll(".modal-card");
    for (var i = 0; i < panels.length; i++) panels[i].className = panels[i].className.replace(/\s?active/g, "");
}

function openThread(threadId, address) {
    if (!window.AndroidMessages) return;
    activeThreadId = threadId;
    activeAddress = address;
    $("threadTitle").textContent = address || "Conversation";
    $("threadSubtitle").textContent = "SMS · ON DEVICE";
    $("replyBody").value = "";
    AndroidMessages.markRead(threadId);
    try {
        var messages = JSON.parse(AndroidMessages.getMessages(threadId));
        var box = $("threadMessages");
        while (box.firstChild) box.removeChild(box.firstChild);
        if (!messages.length) {
            var empty = document.createElement("div");
            empty.className = "empty-state";
            empty.textContent = "No messages in this conversation.";
            box.appendChild(empty);
        }
        for (var i = 0; i < messages.length; i++) {
            var message = messages[i];
            var sent = Number(message.type) === 2 || Number(message.type) === 3 || Number(message.type) === 5 || Number(message.type) === 6;
            var row = document.createElement("div");
            row.className = "bubble-row" + (sent ? " sent" : "");
            var bubble = document.createElement("div");
            bubble.className = "bubble";
            bubble.textContent = message.body || "";
            var time = document.createElement("div");
            time.className = "bubble-time";
            time.textContent = formatMessageDate(message.date) + (Number(message.type) === 5 ? " · Failed" : "");
            bubble.appendChild(time);
            row.appendChild(bubble);
            box.appendChild(row);
        }
        box.scrollTop = box.scrollHeight;
    } catch (error) {
        showToast("Couldn't open this conversation.");
    }
    openPanel("threadPanel");
    refreshDashboard();
}

function submitMessage(address, body, fromThread, subscriptionId) {
    var cleanAddress = (address || "").trim();
    var cleanBody = (body || "").trim();
    if (!cleanAddress || !cleanBody) {
        showToast(!cleanAddress ? "Enter a phone number." : "Write a message first.");
        return false;
    }
    if (!window.AndroidMessages || !AndroidMessages.isDefaultSmsApp()) {
        showToast("Set Messages as your default SMS app first.");
        return false;
    }
    if (!AndroidMessages.hasSmsPermissions()) {
        AndroidMessages.requestSmsPermissions();
        return false;
    }
    var numericSubscriptionId = Number(subscriptionId);
    if (isNaN(numericSubscriptionId) || numericSubscriptionId < 0) {
        if (simInfo.needsPermission) {
            AndroidMessages.requestPhoneStatePermission();
            showToast("Allow Phone permission, then select a SIM.");
        } else if (!simInfo.supported && Number(simInfo.apiLevel) < 22) showToast("Choosing a SIM requires Android 5.1 or newer.");
        else if (!simInfo.supported) showToast("SIM selection is unavailable on this device.");
        else if (!simInfo.sims.length) showToast("No active SIM is available.");
        else showToast("Select SIM 1, SIM 2, or another active SIM before sending.");
        return false;
    }
    var sent = AndroidMessages.sendSms(cleanAddress, cleanBody, numericSubscriptionId);
    if (!sent) return false;
    showToast("SMS submitted to your carrier.");
    if (fromThread && activeThreadId >= 0) {
        window.setTimeout(function () { openThread(activeThreadId, activeAddress); }, 500);
    } else {
        $("composeBody").value = "";
        window.setTimeout(refreshDashboard, 500);
    }
    return true;
}

function setExternalRecipient(recipient) {
    $("recipient").value = recipient || "";
    $("recipient").focus();
}

function updateSupport() {
    var selected = SUPPORT[$("coin").value] || SUPPORT.btc;
    $("networkLabel").textContent = selected.label;
    $("walletAddress").textContent = selected.address;
}

function bindEvents() {
    $("btnTheme").addEventListener("click", function () { openPanel("themePanel"); });
    $("btnAbout").addEventListener("click", function () { updateSupport(); openPanel("aboutPanel"); });
    $("btnRefresh").addEventListener("click", syncInbox);
    $("btnDefault").addEventListener("click", function () {
        if (snapshot.isDefault && !snapshot.permissions) AndroidMessages.requestSmsPermissions();
        else AndroidMessages.requestDefaultSmsApp();
    });
    $("btnAll").addEventListener("click", function () { refreshDashboard(); openPanel("allPanel"); });
    $("themeHex").addEventListener("input", function () {
        var hex = validHex($("themeHex").value);
        $("themeError").textContent = hex ? "" : "Enter a valid HEX color, such as #FFB76B.";
        if (hex) $("themePreview").style.backgroundColor = hex;
    });
    $("btnThemeApply").addEventListener("click", function () {
        if (!applyTheme($("themeHex").value, true)) { $("themeError").textContent = "Enter a valid HEX color, such as #FFB76B."; return; }
        closePanels();
        showToast("Theme color saved.");
    });
    $("btnThemeReset").addEventListener("click", function () { applyTheme(DEFAULT_THEME, true); $("themeError").textContent = ""; });
    $("coin").addEventListener("change", updateSupport);
    $("btnCopy").addEventListener("click", function () {
        if (window.AndroidMessages) AndroidMessages.copyText($("walletAddress").textContent);
        showToast("Support address copied.");
    });
    $("btnGithub").addEventListener("click", function () { if (window.AndroidMessages) AndroidMessages.openRepository(); });
    $("composeForm").addEventListener("submit", function (event) {
        event.preventDefault();
        if (submitMessage($("recipient").value, $("composeBody").value, false, selectedSimValue())) $("composeBody").value = "";
    });
    $("replyForm").addEventListener("submit", function (event) {
        event.preventDefault();
        if (submitMessage(activeAddress, $("replyBody").value, true, Number($("threadSim").value))) $("replyBody").value = "";
    });
    $("composeSim").addEventListener("change", function () { onSimSelectionChanged($("composeSim")); });
    $("threadSim").addEventListener("change", function () { onSimSelectionChanged($("threadSim")); });
    var closeButtons = document.querySelectorAll("[data-close]");
    for (var i = 0; i < closeButtons.length; i++) closeButtons[i].addEventListener("click", closePanels);
    $("overlay").addEventListener("click", function (event) { if (event.target === $("overlay")) closePanels(); });
    document.addEventListener("keydown", function (event) { if (event.key === "Escape") closePanels(); });
}

function nativeReady(nativeTheme) {
    bindEvents();
    var savedTheme = nativeTheme || DEFAULT_THEME;
    try { savedTheme = localStorage.getItem("uniqueSelectMessages.theme") || savedTheme; } catch (ignored) {}
    applyTheme(savedTheme, false);
    updateSupport();
    refreshDashboard();
    refreshSimSelectors();
}

window.refreshDashboard = refreshDashboard;
window.refreshSimSelectors = refreshSimSelectors;
window.setExternalRecipient = setExternalRecipient;
window.openThread = openThread;
window.nativeReady = nativeReady;
