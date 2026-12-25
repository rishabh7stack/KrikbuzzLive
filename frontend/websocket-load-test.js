
import WebSocket from "ws";

const CLIENT_COUNT = 50;
const MATCH_ID = "demo";
const BASE_URL = "ws://localhost:8080/ws";

const API_URL =
    "http://localhost:8080/api/matches/demo/balls/latest-seq";

const RUN_DURATION_MS = 30000;

let latestSeq = 23236;

const clients = [];
const receivedByClient = new Map();
const latencies = [];
const errors = [];

let totalMessages = 0;
let completedConnections = 0;

async function getLatestSequence() {
    const response = await fetch(API_URL);

    if (!response.ok) {
        throw new Error(
            `Latest sequence API returned HTTP ${response.status}`
        );
    }

    const data = await response.json();

    if (typeof data.latestSeq !== "number") {
        throw new Error("Invalid latestSeq response");
    }

    return data.latestSeq;
}

function connectClient(clientId, since) {

    return new Promise((resolve) => {

        const url =
            `${BASE_URL}?matchId=${MATCH_ID}&since=${since}`;

        const ws = new WebSocket(url);

        const receivedSeqs = new Set();

        receivedByClient.set(clientId, receivedSeqs);

        ws.on("open", () => {
            completedConnections++;
            resolve(ws);
        });

        ws.on("message", (raw) => {

            const receivedAt = Date.now();

            try {

                const message = JSON.parse(raw.toString());

                if (message.type !== "ball") {
                    return;
                }

                const seq = Number(message.seq);

                if (!Number.isInteger(seq)) {
                    errors.push(
                        `Client ${clientId}: invalid sequence`
                    );
                    return;
                }

                if (receivedSeqs.has(seq)) {
                    return;
                }

                receivedSeqs.add(seq);
                totalMessages++;

                const ballTime =
                    message.ball?.createdAt ??
                    message.ball?.timestamp;

                if (ballTime) {

                    const timestamp = new Date(ballTime).getTime();

                    if (Number.isFinite(timestamp)) {
                        latencies.push(
                            receivedAt - timestamp
                        );
                    }
                }

            } catch (error) {

                errors.push(
                    `Client ${clientId}: ${error.message}`
                );
            }
        });

        ws.on("error", (error) => {

            errors.push(
                `Client ${clientId}: ${error.message}`
            );

            resolve(null);
        });

        ws.on("close", () => {
            // Connection closed.
        });
    });
}

async function main() {

    console.log("\nKRIKBUZZ WEBSOCKET LOAD TEST");
    console.log("--------------------------------");

   latestSeq = 23236;

    console.log("Starting sequence:", latestSeq);
    console.log("Connecting clients:", CLIENT_COUNT);

    for (let i = 1; i <= CLIENT_COUNT; i++) {

        const ws = await connectClient(i, latestSeq);

        if (ws) {
            clients.push(ws);
        }
    }

    console.log(
        `Connected clients: ${completedConnections}/${CLIENT_COUNT}`
    );

    console.log("Waiting for live balls...");

    await new Promise(resolve =>
        setTimeout(resolve, RUN_DURATION_MS)
    );

    for (const ws of clients) {

        if (ws.readyState === WebSocket.OPEN) {
            ws.close();
        }
    }

    const allSequences = new Set();

    for (const seqs of receivedByClient.values()) {
        for (const seq of seqs) {
            allSequences.add(seq);
        }
    }

    console.log("\nTEST RESULTS");
    console.log("--------------------------------");

    console.log("Connected clients:", completedConnections);
    console.log("Total unique balls received:", allSequences.size);
    console.log("Total client deliveries:", totalMessages);
    console.log("Errors:", errors.length);

    const counts = [...receivedByClient.values()]
        .map(seqs => seqs.size);

    console.log(
        "Minimum balls received by one client:",
        counts.length ? Math.min(...counts) : 0
    );

    console.log(
        "Maximum balls received by one client:",
        counts.length ? Math.max(...counts) : 0
    );

    if (latencies.length) {

        latencies.sort((a, b) => a - b);

        const average =
            latencies.reduce((sum, value) => sum + value, 0)
            / latencies.length;

        console.log(
            "Average timestamp-based latency:",
            `${average.toFixed(2)} ms`
        );

    } else {

        console.log(
            "Latency: unavailable (ball timestamp missing)"
        );
    }

    console.log("\nSample errors:");

    errors.slice(0, 10).forEach(error => {
        console.log("-", error);
    });

    console.log("\nTest finished.");
}

main().catch(error => {
    console.error("Load test failed:", error.message);

    for (const ws of clients) {
        if (ws.readyState === WebSocket.OPEN) {
            ws.close();
        }
    }

    process.exitCode = 1;
});
