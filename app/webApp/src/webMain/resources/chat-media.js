(() => {
    "use strict";

    let microphoneOpened = false;
    const voiceFormats = [
        { mime: "audio/mp4;codecs=mp4a.40.2", type: "audio/mp4", filename: "voice.m4a" },
        { mime: "audio/mp4", type: "audio/mp4", filename: "voice.m4a" },
        { mime: "audio/webm;codecs=opus", type: "audio/webm", filename: "voice.webm" },
        { mime: "audio/ogg;codecs=opus", type: "audio/ogg", filename: "voice.ogg" },
    ];

    function runOperation(success, failure, work) {
        let cancelled = false;
        let dispose;
        const operation = {
            get cancelled() { return cancelled; },
            onCancel(callback) {
                if (cancelled) callback();
                else dispose = callback;
            },
        };
        async function run() {
            let result;
            try {
                result = await work(operation);
            } catch {
                if (!cancelled) failure();
                return;
            }
            if (!cancelled) success(result ?? null);
        }
        run();
        return () => {
            if (cancelled) return;
            cancelled = true;
            dispose?.();
        };
    }

    const typesByExtension = {
        avif: "image/avif", bmp: "image/bmp", gif: "image/gif", heic: "image/heic", heif: "image/heif",
        jpeg: "image/jpeg", jpg: "image/jpeg", png: "image/png", webp: "image/webp",
        "3gp": "video/3gpp", "3g2": "video/3gpp2", avi: "video/x-msvideo",
        mkv: "video/x-matroska", mov: "video/quicktime", mp4: "video/mp4", m4v: "video/mp4",
        mpeg: "video/mpeg", mpg: "video/mpeg", ogv: "video/ogg", webm: "video/webm",
    };
    const supportedMediaTypes = new Set([...Object.values(typesByExtension), "image/jpg", "video/avi"]);

    function contentType(file) {
        const type = file.type.toLowerCase();
        if (type !== "" && type !== "application/octet-stream") return type === "video/x-m4v" ? "video/mp4" : type;
        const extension = file.name.includes(".") ? file.name.split(".").pop().toLowerCase() : "";
        return Object.prototype.hasOwnProperty.call(typesByExtension, extension) ? typesByExtension[extension] : "application/octet-stream";
    }

    function pickFiles(operation, accept, count, byteLimit) {
        if (count < 1 || byteLimit < 1) return [];
        return new Promise((resolve, reject) => {
            const input = document.createElement("input");
            input.type = "file";
            input.accept = accept;
            input.multiple = count > 1;
            input.hidden = true;
            function close() {
                input.remove();
                input.onchange = null;
                input.oncancel = null;
            }
            operation.onCancel(() => {
                close();
                resolve([]);
            });
            input.onchange = () => {
                const files = Array.from(input.files);
                close();
                const valid = files.length <= count && files.every(file => {
                    const type = contentType(file);
                    return file.size > 0 && (!accept || (type.startsWith(accept.slice(0, -1)) && supportedMediaTypes.has(type)));
                });
                const size = files.reduce((total, file) => total + file.size, 0);
                if (valid && size <= byteLimit) resolve(files);
                else reject(new Error("Invalid file selection"));
            };
            input.oncancel = () => {
                close();
                resolve([]);
            };
            document.body.append(input);
            try {
                if (input.showPicker) input.showPicker();
                else input.click();
            } catch (error) {
                close();
                reject(error);
            }
        });
    }

    function mediaButton(symbol, label) {
        const button = document.createElement("button");
        button.type = "button";
        setMediaButton(button, symbol, label);
        return button;
    }

    function setMediaButton(button, symbol, label) {
        button.textContent = symbol;
        button.setAttribute("aria-label", label);
        button.title = label;
    }

    function setupMediaZoom(stage, media, zoomIn, zoomOut, signal) {
        let scale = 1;
        let x = 0;
        let y = 0;
        const pointers = new Map();
        const measure = () => stage.getBoundingClientRect();

        function transform(factor = 1, focus, dx = 0, dy = 0) {
            const rect = measure();
            const next = Math.max(1, Math.min(4, scale * factor));
            const anchorX = focus ? focus.x - rect.left - rect.width / 2 : 0;
            const anchorY = focus ? focus.y - rect.top - rect.height / 2 : 0;
            const width = media.videoWidth ?? media.naturalWidth;
            const height = media.videoHeight ?? media.naturalHeight;
            const fit = width && height ? Math.min(rect.width / width, rect.height / height) : 0;
            const limits = [
                Math.max(0, (width * fit * next - rect.width) / 2),
                Math.max(0, (height * fit * next - rect.height) / 2),
            ];
            x = Math.max(-limits[0], Math.min(limits[0], (x - anchorX) * next / scale + anchorX + dx));
            y = Math.max(-limits[1], Math.min(limits[1], (y - anchorY) * next / scale + anchorY + dy));
            scale = next;
            media.style.transform = "translate(" + x + "px, " + y + "px) scale(" + scale + ")";
            zoomOut.disabled = scale <= 1;
            zoomIn.disabled = scale >= 4 || !fit;
            stage.classList.toggle("zoomed", scale > 1);
        }

        function gesture() {
            const [a, b] = pointers.values();
            if (!b) return { x: a.x, y: a.y, span: 0 };
            return { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2, span: Math.hypot(a.x - b.x, a.y - b.y) };
        }

        zoomIn.onclick = () => transform(1.5);
        zoomOut.onclick = () => transform(1 / 1.5);
        stage.addEventListener("pointerdown", event => {
            if (event.button !== 0 || pointers.size >= 2) return;
            event.preventDefault();
            stage.setPointerCapture(event.pointerId);
            pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
        }, { signal });
        document.addEventListener("pointermove", event => {
            if (!pointers.has(event.pointerId)) return;
            const from = gesture();
            pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
            const to = gesture();
            transform(from.span > 0 ? to.span / from.span : 1, from, to.x - from.x, to.y - from.y);
        }, { signal });
        for (const event of ["pointerup", "pointercancel"]) {
            document.addEventListener(event, event => pointers.delete(event.pointerId), { signal });
        }
        window.addEventListener("blur", () => pointers.clear(), { signal });
        stage.addEventListener("wheel", event => {
            event.preventDefault();
            transform(Math.exp(-event.deltaY * 0.003), { x: event.clientX, y: event.clientY });
        }, { signal, passive: false });
        media.addEventListener("load", () => transform(), { signal });
        media.addEventListener("loadedmetadata", () => transform(), { signal });
        const observer = new ResizeObserver(() => transform());
        observer.observe(stage);
        signal.addEventListener("abort", () => observer.disconnect(), { once: true });
        transform();
    }

    function setupVideoControls(panel, video, labels, signal) {
        const bar = document.createElement("footer");
        const play = mediaButton("▶", labels.play);
        const mute = mediaButton("♬", labels.mute);
        const fullscreen = mediaButton("⛶", labels.fullscreen);
        const progress = document.createElement("input");
        progress.type = "range";
        progress.min = "0";
        progress.max = "0";
        progress.step = "any";
        progress.setAttribute("aria-label", labels.progress);
        const time = document.createElement("span");
        time.className = "chat-media-time";
        bar.append(play, progress, time, mute, fullscreen);
        panel.append(bar);

        function timeLabel(seconds) {
            const whole = Math.floor(seconds || 0);
            return Math.floor(whole / 60) + ":" + String(whole % 60).padStart(2, "0");
        }

        function refresh() {
            const duration = Number.isFinite(video.duration) ? video.duration : 0;
            setMediaButton(play, video.paused ? "▶" : "Ⅱ", video.paused ? labels.play : labels.pause);
            setMediaButton(mute, video.muted ? "♪" : "♬", video.muted ? labels.unmute : labels.mute);
            progress.disabled = duration <= 0;
            progress.max = String(duration);
            progress.value = String(video.currentTime);
            time.textContent = timeLabel(video.currentTime) + " / " + timeLabel(duration);
            progress.setAttribute("aria-valuetext", time.textContent);
        }

        for (const event of ["loadedmetadata", "durationchange", "timeupdate", "play", "pause", "ended", "volumechange"]) {
            video.addEventListener(event, refresh, { signal });
        }
        progress.oninput = () => { video.currentTime = Number(progress.value); };
        play.onclick = () => {
            if (video.paused) video.play().catch(() => {});
            else video.pause();
        };
        mute.onclick = () => { video.muted = !video.muted; };
        let expanded = false;

        function updateFullscreen(active) {
            expanded = active;
            panel.classList.toggle("fullscreen", active);
            setMediaButton(fullscreen, active ? "×" : "⛶", active ? labels.exitFullscreen : labels.fullscreen);
        }

        fullscreen.onclick = async () => {
            if (expanded) {
                if (document.fullscreenElement === panel) await document.exitFullscreen().catch(() => {});
                else updateFullscreen(false);
            } else {
                updateFullscreen(true);
                if (panel.requestFullscreen && document.fullscreenEnabled) {
                    await panel.requestFullscreen().catch(() => {});
                }
            }
        };
        document.addEventListener("fullscreenchange", () => updateFullscreen(document.fullscreenElement === panel), { signal });
        signal.addEventListener("abort", () => {
            if (document.fullscreenElement === panel) document.exitFullscreen().catch(() => {});
        }, { once: true });
        panel.addEventListener("keydown", event => {
            if (event.key === "Escape" && expanded && !document.fullscreenElement) {
                event.preventDefault();
                updateFullscreen(false);
            }
        }, { signal });
        refresh();
    }

    function playMedia(operation, tag, filename, contentType, parts, dismiss, labels) {
        return new Promise((resolve, reject) => {
            const dialog = document.createElement("dialog");
            if (!dialog.showModal) throw new Error("Media dialogs are unavailable");
            const media = document.createElement(tag);
            if (tag !== "img" && !media.canPlayType(contentType)) throw new Error("Unsupported media");

            const url = URL.createObjectURL(new Blob(parts, { type: contentType }));
            const listeners = new AbortController();
            const panel = document.createElement("section");
            panel.className = "chat-media-panel";
            const header = document.createElement("header");
            const title = document.createElement("span");
            const button = mediaButton("×", dismiss);
            const stage = document.createElement("div");
            stage.className = "chat-media-stage";
            const stageSlot = document.createElement("div");
            stageSlot.className = "chat-media-stage-slot";
            const zoomBar = document.createElement("div");
            zoomBar.className = "chat-media-zoom";
            const zoomOut = mediaButton("−", labels.zoomOut);
            const zoomIn = mediaButton("+", labels.zoomIn);
            zoomBar.append(zoomOut, zoomIn);
            title.textContent = filename;
            title.title = filename;
            button.autofocus = true;
            button.onclick = () => dialog.close();
            header.append(title, button);
            dialog.className = "chat-media-dialog";
            dialog.setAttribute("aria-label", filename);

            function pauseWhenHidden() {
                if (document.hidden && tag === "video") media.pause();
            }

            function close() {
                listeners.abort();
                dialog.onclose = null;
                media.onerror = null;
                document.removeEventListener("visibilitychange", pauseWhenHidden);
                if (tag !== "img") media.pause();
                if (dialog.open) dialog.close();
                dialog.remove();
                media.removeAttribute("src");
                if (tag !== "img") media.load();
                URL.revokeObjectURL(url);
            }

            operation.onCancel(() => {
                close();
                resolve();
            });
            dialog.onclose = () => {
                close();
                resolve();
            };
            media.onerror = () => {
                close();
                reject(new Error("Media could not be decoded"));
            };
            if (tag === "img") {
                media.alt = filename;
            } else {
                media.playsInline = true;
            }
            media.src = url;
            media.draggable = false;
            stage.append(media);
            stageSlot.append(stage, zoomBar);
            panel.append(header, stageSlot);
            if (tag === "video") setupVideoControls(panel, media, labels, listeners.signal);
            setupMediaZoom(stage, media, zoomIn, zoomOut, listeners.signal);
            dialog.append(panel);
            document.body.append(dialog);
            try {
                dialog.showModal();
            } catch (error) {
                close();
                reject(error);
                return;
            }
            if (tag === "video") {
                document.addEventListener("visibilitychange", pauseWhenHidden);
                if (!document.hidden) media.play().catch(() => {});
            }
        });
    }

    function openVoice(operation, contentType, parts) {
        const audio = document.createElement("audio");
        const type = voicePlaybackType(contentType);
        if (!audio.canPlayType(type)) throw new Error("Unsupported voice note");
        const url = URL.createObjectURL(new Blob(parts, { type }));
        let closed = false;

        function close() {
            if (closed) return;
            closed = true;
            audio.pause();
            audio.removeAttribute("src");
            audio.load();
            URL.revokeObjectURL(url);
        }

        operation.onCancel(close);
        audio.preload = "metadata";
        audio.src = url;
        return {
            position: () => !closed && Number.isFinite(audio.currentTime) ? audio.currentTime * 1000 : 0,
            duration: () => !closed && Number.isFinite(audio.duration) ? audio.duration * 1000 : 0,
            isPlaying: () => !closed && !audio.paused && !audio.ended,
            async play() {
                if (closed) return;
                try {
                    await audio.play();
                } catch (error) {
                    if (closed) return;
                    if (error.name !== "NotAllowedError") throw error;
                    audio.pause();
                } finally {
                    if (closed) audio.pause();
                }
            },
            pause: () => audio.pause(),
            seek(position) {
                if (closed || !Number.isFinite(audio.duration)) return;
                audio.currentTime = Math.max(0, Math.min(audio.duration, position / 1000));
            },
            close,
        };
    }

    function voicePlaybackType(contentType) {
        const type = contentType.split(";", 1)[0].toLowerCase();
        if (type === "audio/m4a" || type === "audio/x-m4a") return "audio/mp4";
        if (type === "audio/wave" || type === "audio/x-wav") return "audio/wav";
        return type;
    }

    function saveFile(filename, parts) {
        const url = URL.createObjectURL(new Blob(parts, { type: "application/octet-stream" }));
        const link = document.createElement("a");
        link.download = filename;
        link.href = url;
        link.hidden = true;
        document.body.append(link);
        try {
            link.click();
        } finally {
            link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 10000);
        }
    }

    async function thumbnail(operation, parts) {
        const blob = new Blob(parts);
        const bitmap = await createImageBitmap(blob);
        try {
            if (operation.cancelled) return null;
            const scale = Math.min(1, 480 / Math.max(bitmap.width, bitmap.height));
            const canvas = document.createElement("canvas");
            canvas.width = Math.max(1, Math.round(bitmap.width * scale));
            canvas.height = Math.max(1, Math.round(bitmap.height * scale));
            const context = canvas.getContext("2d");
            if (!context) throw new Error("Canvas is unavailable");
            context.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
            const scaled = await new Promise(resolve => canvas.toBlob(resolve));
            return scaled ? new Uint8Array(await scaled.arrayBuffer()) : null;
        } finally {
            bitmap.close();
        }
    }

    async function permissionState() {
        try {
            return (await navigator.permissions?.query({ name: "microphone" }))?.state;
        } catch {
            return undefined;
        }
    }

    async function recordAudio(operation, seconds, byteLimit) {
        const Recorder = window.MediaRecorder;
        if (!Recorder || !navigator.mediaDevices?.getUserMedia) {
            throw new Error("Microphone recording is unavailable");
        }

        let stream;
        let recording;
        function release() {
            for (const track of stream?.getTracks() ?? []) track.stop();
            stream = null;
        }
        operation.onCancel(() => recording ? recording.cancel() : release());

        try {
            const permission = await permissionState();
            if (operation.cancelled) return null;
            const requested = permission === "prompt" || (permission == null && !microphoneOpened);
            stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1 } });
            microphoneOpened = true;
            if (requested || operation.cancelled) return null;
            const { recorder, format } = startRecorder(Recorder, stream);
            recording = capture(recorder, format, release, seconds, byteLimit);
            return recording;
        } finally {
            if (!recording) release();
        }
    }

    function startRecorder(Recorder, stream) {
        for (const format of voiceFormats) {
            if (Recorder.isTypeSupported && !Recorder.isTypeSupported(format.mime)) continue;
            try {
                const recorder = new Recorder(stream, { mimeType: format.mime, audioBitsPerSecond: 64000 });
                recorder.start(1000);
                const actualType = recorder.mimeType.toLowerCase();
                if (format.type === "audio/mp4" && /codecs?=.*(?:opus|alac)/.test(actualType)) {
                    recorder.stop();
                    continue;
                }
                return { recorder, format };
            } catch {
                // A browser can advertise a MIME type that the active device cannot record.
            }
        }
        throw new Error("No supported voice recording format");
    }

    function capture(recorder, format, release, seconds, byteLimit) {
        const chunks = [];
        let size = 0;
        let settle;
        let settled = false;
        let stopping = false;
        let cancelled = false;
        let finishTimeout;
        const output = new Promise(resolve => { settle = resolve; });
        const durationLimit = setTimeout(stop, seconds * 1000);

        function complete(file, error) {
            if (settled) return;
            settled = true;
            clearTimeout(durationLimit);
            clearTimeout(finishTimeout);
            recorder.ondataavailable = null;
            recorder.onstop = null;
            recorder.onerror = null;
            document.removeEventListener("visibilitychange", onVisibilityChange);
            window.removeEventListener("pagehide", cancel);
            release();
            chunks.length = 0;
            settle({ file, error });
        }

        function onVisibilityChange() {
            if (document.hidden) cancel();
        }

        function stop() {
            if (settled || stopping) return;
            stopping = true;
            clearTimeout(durationLimit);
            try {
                if (recorder.state !== "inactive") recorder.stop();
                if (!settled) {
                    finishTimeout = setTimeout(() => complete(null, new Error("Voice recording did not finish")), 3000);
                }
            } catch (error) {
                complete(null, error);
            } finally {
                release();
            }
        }

        function cancel() {
            cancelled = true;
            stop();
            complete(null);
        }

        recorder.ondataavailable = ({ data }) => {
            if (!data.size) return;
            size += data.size;
            if (size > byteLimit) {
                stop();
                complete(null, new Error("Voice recording exceeds the attachment limit"));
            } else {
                chunks.push(data);
            }
        };
        recorder.onstop = () => {
            complete(chunks.length ? new File(chunks, format.filename, { type: format.type }) : null);
        };
        recorder.onerror = ({ error }) => {
            stop();
            complete(null, error || new Error("Voice recording was interrupted"));
        };
        document.addEventListener("visibilitychange", onVisibilityChange);
        window.addEventListener("pagehide", cancel);

        return {
            cancel,
            async finish() {
                stop();
                const { file, error } = await output;
                if (cancelled) return null;
                if (error) throw error;
                return file;
            },
        };
    }

    function encodeChunk(data, start, end) {
        const slices = [];
        for (let offset = start; offset < end; offset += 16384) {
            slices.push(String.fromCharCode(...data.subarray(offset, Math.min(end, offset + 16384))));
        }
        return btoa(slices.join(""));
    }

    globalThis.TrackTalkChatMedia = {
        cancel: operation => operation(),
        pick: (accept, count, bytes, success, failure) =>
            runOperation(success, failure, operation => pickFiles(operation, accept, count, bytes)),
        record: (seconds, bytes, success, failure) =>
            runOperation(success, failure, operation => recordAudio(operation, seconds, bytes)),
        finishRecording: (recording, success, failure) => runOperation(success, failure, operation => {
            operation.onCancel(() => recording.cancel());
            return recording.finish();
        }),
        cancelRecording: recording => recording.cancel(),
        filename: file => file.name,
        fileSize: file => file.size,
        contentType,
        read: (file, success, failure) => runOperation(success, failure, async () => new Uint8Array(await file.arrayBuffer())),
        byteLength: data => data.byteLength,
        encodeChunk,
        createParts: () => [],
        appendPart: (parts, base64) => parts.push(Uint8Array.from(atob(base64), char => char.charCodeAt(0))),
        thumbnail: (parts, success, failure) => runOperation(success, failure, operation => thumbnail(operation, parts)),
        play: (tag, filename, type, parts, dismiss, labels, success, failure) =>
            runOperation(success, failure, operation => playMedia(operation, tag, filename, type, parts, dismiss, JSON.parse(labels))),
        openVoice: (type, parts, success, failure) => runOperation(success, failure, operation => openVoice(operation, type, parts)),
        voicePosition: player => player.position(),
        voiceDuration: player => player.duration(),
        voiceIsPlaying: player => player.isPlaying(),
        playVoice: (player, success, failure) => runOperation(success, failure, operation => {
            operation.onCancel(() => player.pause());
            return player.play();
        }),
        pauseVoice: player => player.pause(),
        seekVoice: (player, position) => player.seek(position),
        closeVoice: player => player.close(),
        save: (filename, parts, success, failure) => runOperation(success, failure, () => saveFile(filename, parts)),
    };
})();
