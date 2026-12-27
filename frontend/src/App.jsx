import { useState, useEffect, useRef, useCallback } from "react";
import "./App.css";

const API = (import.meta.env.VITE_API_BASE_URL || "http://localhost:8080").replace(/\/$/, "");
const WS = (import.meta.env.VITE_WS_BASE_URL || API.replace(/^http/, "ws")).replace(/\/$/, "");

const INITIAL_SCORE = {
  runs: 0,
  wickets: 0,
  overs: "0.0",
  runRate: 0,
  legalBalls: 0,
  matchCycle: 1
};

const readOfflineSnapshot = () => {
  try {
    return JSON.parse(localStorage.getItem("krikbuzz_offline_scorecard") || "null");
  } catch {
    return null;
  }
};

const authInputStyle = {
  width: "100%", padding: "13px 14px", borderRadius: 9,
  border: "1px solid #34435a", background: "#0c1422",
  color: "#f4f5f7", outline: "none", fontSize: 14
};

function App() {
  // Authentication
  const [isAuthenticated, setIsAuthenticated] = useState(
    Boolean(sessionStorage.getItem("krikbuzz_token"))
  );
  const [authMode, setAuthMode] = useState("login");
  const [authName, setAuthName] = useState("");
  const [authEmail, setAuthEmail] = useState("");
  const [authPassword, setAuthPassword] = useState("");
  const [showAuthPassword, setShowAuthPassword] = useState(false);
  const [authLoading, setAuthLoading] = useState(false);
  const [authError, setAuthError] = useState("");
  const [currentUser, setCurrentUser] = useState(() => {
    try {
      return JSON.parse(sessionStorage.getItem("krikbuzz_user") || "null");
    } catch {
      return null;
    }
  });
  const [activePage, setActivePage] = useState("Live Matches");
  const [activeTab, setActiveTab] = useState("Commentary");
  const [profileOpen, setProfileOpen] = useState(false);
  const [aiQuestion, setAiQuestion] = useState("");
  const [aiMessages, setAiMessages] = useState([]);
  const [aiLoading, setAiLoading] = useState(false);
  const [aiError, setAiError] = useState("");
  const [voiceListening, setVoiceListening] = useState(false);
  const [voiceEnabled, setVoiceEnabled] = useState(true);
  const recognitionRef = useRef(null);
  const voiceTranscriptRef = useRef("");
  const voiceSilenceTimerRef = useRef(null);

  const [offlineSnapshot] = useState(readOfflineSnapshot);
  const [isOffline, setIsOffline] = useState(!navigator.onLine);
  const [wicketAlertsEnabled, setWicketAlertsEnabled] = useState(
    typeof Notification !== "undefined" &&
    Notification.permission === "granted" &&
    localStorage.getItem("krikbuzz_wicket_alerts") !== "off"
  );
  const [wicketAlertMessage, setWicketAlertMessage] = useState("");
  const [match, setMatch] = useState(() => offlineSnapshot?.match || null);
  const [score, setScore] = useState(() => offlineSnapshot?.score || INITIAL_SCORE);

  const [currentInnings, setCurrentInnings] = useState(() => offlineSnapshot?.currentInnings || 1);
  const [nextEligibleOver, setNextEligibleOver] = useState(0);
  const [inningsComplete, setInningsComplete] = useState(false);

  const [commentaries, setCommentaries] = useState([]);
  const [connectionStatus, setConnectionStatus] = useState("CONNECTING");

  const [loading, setLoading] = useState(true);
  const [apiError, setApiError] = useState("");
  const [lastUpdated, setLastUpdated] = useState(null);

  const [selectedBucket, setSelectedBucket] = useState("");
  const [predictionLoading, setPredictionLoading] = useState(false);
  const [predictionMessage, setPredictionMessage] = useState("");
  const [predictionError, setPredictionError] = useState("");
  const [submittedPrediction, setSubmittedPrediction] = useState(null);

  const [leaderboard, setLeaderboard] = useState([]);
  const [leaderboardLoading, setLeaderboardLoading] = useState(true);
  const [leaderboardRefreshing, setLeaderboardRefreshing] = useState(false);
  const [leaderboardError, setLeaderboardError] = useState("");

  // Fan chat state
  const [chatMessages, setChatMessages] = useState([]);
  const [chatText, setChatText] = useState("");
  const [chatLoading, setChatLoading] = useState(false);
  const [chatSending, setChatSending] = useState(false);
  const [chatError, setChatError] = useState("");
  const [chatSuccess, setChatSuccess] = useState("");
  const chatEndRef = useRef(null);

  const lastSeqRef = useRef(0);
  const scoreRequestRef = useRef(0);
  const socketRef = useRef(null);
  const reconnectTimerRef = useRef(null);
  const activeRef = useRef(true);

  const predictionKey = `${score.matchCycle}-${currentInnings}-${nextEligibleOver}`;

  useEffect(() => {
    const updateOnlineStatus = () => setIsOffline(!navigator.onLine);
    window.addEventListener("online", updateOnlineStatus);
    window.addEventListener("offline", updateOnlineStatus);
    return () => {
      window.removeEventListener("online", updateOnlineStatus);
      window.removeEventListener("offline", updateOnlineStatus);
    };
  }, []);

  useEffect(() => {
    if (!match) return;
    try {
      localStorage.setItem("krikbuzz_offline_scorecard", JSON.stringify({
        match,
        score,
        currentInnings,
        savedAt: new Date().toISOString()
      }));
    } catch {
      // Keep the live experience working if browser storage is unavailable.
    }
  }, [match, score, currentInnings]);

  const enableWicketAlerts = async () => {
    if (wicketAlertsEnabled) {
      localStorage.setItem("krikbuzz_wicket_alerts", "off");
      setWicketAlertsEnabled(false);
      setWicketAlertMessage("Wicket alerts are turned off.");
      return;
    }
    if (!("Notification" in window)) {
      setWicketAlertMessage("This browser does not support notifications.");
      return;
    }
    try {
      const permission = Notification.permission === "default"
        ? await Notification.requestPermission()
        : Notification.permission;
      if (permission !== "granted") {
        setWicketAlertsEnabled(false);
        setWicketAlertMessage("Notifications are blocked. Allow them in Chrome site settings, then try again.");
        return;
      }
      localStorage.setItem("krikbuzz_wicket_alerts", "on");
      setWicketAlertsEnabled(true);
      const options = {
        body: "You’ll get an alert when a wicket falls while Krikbuzz Live is open.",
        icon: "/pwa-icon.svg",
        tag: "krikbuzz-wicket-ready"
      };
      const registration = "serviceWorker" in navigator
        ? await navigator.serviceWorker.getRegistration()
        : null;
      if (registration) await registration.showNotification("Krikbuzz alerts enabled", options);
      else new Notification("Krikbuzz alerts enabled", options);
      setWicketAlertMessage("Test notification sent. Keep Krikbuzz open during the live match for wicket alerts.");
    } catch (error) {
      console.error("Could not enable wicket notifications:", error);
      setWicketAlertsEnabled(false);
      localStorage.setItem("krikbuzz_wicket_alerts", "off");
      setWicketAlertMessage("Could not show a test notification. Check Chrome notification settings.");
    }
  };

  const getHeaders = () => {
    const token = sessionStorage.getItem("krikbuzz_token");

    if (!token) {
      throw new Error("JWT token missing. Please login again.");
    }

    return {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json"
    };
  };

  // ---------------- AUTHENTICATION ----------------

  const submitAuth = async (event) => {
    event.preventDefault();
    setAuthError("");

    if (!authEmail.trim() || !authPassword) {
      setAuthError("Please enter your email and password.");
      return;
    }
    if (authMode === "signup" && !authName.trim()) {
      setAuthError("Please enter your name.");
      return;
    }

    setAuthLoading(true);
    try {
      const endpoint = authMode === "login" ? "/api/auth/login" : "/api/auth/signup";
      const payload = authMode === "login"
        ? { email: authEmail.trim(), password: authPassword }
        : { name: authName.trim(), email: authEmail.trim(), password: authPassword };

      let response = await fetch(`${API}${endpoint}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload)
      });

      // Older backend builds may expose /register instead of /signup.
      if (authMode === "signup" && response.status === 404) {
        response = await fetch(`${API}/api/auth/register`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload)
        });
      }

      const data = await response.json().catch(() => ({}));
      if (!response.ok) {
        throw new Error(data.message || data.error || `Authentication failed (${response.status}).`);
      }

      const token = data.token || data.accessToken || data.jwt;
      if (!token) {
        throw new Error("Server response did not contain a JWT token. Check the auth API response.");
      }

      const user = data.user || {
        name: authName.trim() || authEmail.trim().split("@")[0],
        email: authEmail.trim()
      };

      sessionStorage.setItem("krikbuzz_token", token);
      sessionStorage.setItem("krikbuzz_user", JSON.stringify(user));
      setCurrentUser(user);
      setAuthPassword("");
      setIsAuthenticated(true);
    } catch (error) {
      setAuthError(error.message || "Unable to authenticate. Please try again.");
    } finally {
      setAuthLoading(false);
    }
  };

  const logout = () => {
    sessionStorage.removeItem("krikbuzz_token");
    sessionStorage.removeItem("krikbuzz_user");
    setCurrentUser(null);
    setIsAuthenticated(false);
    setMatch(null);
    setScore(INITIAL_SCORE);
    setCommentaries([]);
    setChatMessages([]);
    setLeaderboard([]);
    setConnectionStatus("DISCONNECTED");
  };

  // ---------------- ASK THE MATCH AI ----------------
  const askMatchAI = async (event, presetQuestion) => {
    event?.preventDefault?.();
    const question = (presetQuestion ?? aiQuestion).trim();
    if (!question || aiLoading) return;

    setAiQuestion("");
    setAiError("");
    setAiMessages(previous => [...previous, { role: "user", text: question }]);
    setAiLoading(true);
    try {
      const response = await fetch(`${API}/api/matches/demo/ask`, {
        method: "POST",
        headers: getHeaders(),
        body: JSON.stringify({ question })
      });
      const data = await response.json().catch(() => ({}));
      if (!response.ok) throw new Error(data.message || data.error || `AI request failed (${response.status}).`);
      setAiMessages(previous => [...previous, {
        role: "assistant", text: data.answer || "I couldn't generate an answer right now.",
        source: data.source || "match-data"
      }]);
      if (voiceEnabled && "speechSynthesis" in window) {
        window.speechSynthesis.cancel();
        const utterance = new SpeechSynthesisUtterance(data.answer || "I could not generate an answer right now.");
        utterance.lang = "en-IN";
        utterance.rate = 1;
        window.speechSynthesis.speak(utterance);
      }
    } catch (error) {
      setAiError(error.message || "Unable to reach Match AI.");
    } finally {
      setAiLoading(false);
    }
  };

  const startVoiceQuestion = () => {
    const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRecognition) {
      setAiError("Voice input is not supported in this browser. Try Chrome on Android or desktop.");
      return;
    }
    if (aiLoading || voiceListening) return;

    window.speechSynthesis?.cancel();
    voiceTranscriptRef.current = "";
    if (voiceSilenceTimerRef.current) window.clearTimeout(voiceSilenceTimerRef.current);
    const recognition = new SpeechRecognition();
    recognition.lang = "en-IN";
    recognition.continuous = true;
    recognition.interimResults = true;
    recognition.maxAlternatives = 1;
    recognitionRef.current = recognition;

    recognition.onstart = () => {
      setAiError("");
      setVoiceListening(true);
    };
    recognition.onerror = (event) => {
      setVoiceListening(false);
      if (event.error === "not-allowed") {
        setAiError("Microphone permission denied. Allow microphone access and try again.");
      } else if (event.error !== "no-speech" && event.error !== "aborted") {
        setAiError("Voice input failed. Please try again or type your question.");
      }
    };
    recognition.onresult = (event) => {
      // Merge finalized speech segments into one question.
      for (let i = event.resultIndex; i < event.results.length; i += 1) {
        const result = event.results[i];
        if (result.isFinal) {
          const phrase = result[0]?.transcript?.trim();
          if (phrase) {
            voiceTranscriptRef.current = [voiceTranscriptRef.current, phrase].filter(Boolean).join(" ");
          }
        }
      }

      // Every new speech result resets the 3-second silence countdown.
      if (voiceSilenceTimerRef.current) window.clearTimeout(voiceSilenceTimerRef.current);
      voiceSilenceTimerRef.current = window.setTimeout(() => {
        voiceSilenceTimerRef.current = null;
        recognition.stop();
      }, 3000);
    };
    recognition.onend = () => {
      setVoiceListening(false);
      recognitionRef.current = null;
      if (voiceSilenceTimerRef.current) {
        window.clearTimeout(voiceSilenceTimerRef.current);
        voiceSilenceTimerRef.current = null;
      }
      const transcript = voiceTranscriptRef.current.trim();
      voiceTranscriptRef.current = "";

      // Send the complete phrase automatically after the silence timeout ends recognition.
      if (transcript) {
        setAiQuestion(transcript);
        askMatchAI(null, transcript);
      }
    };

    try {
      recognition.start();
    } catch {
      setVoiceListening(false);
      setAiError("Could not start microphone. Please try again.");
    }
  };
  const stopVoiceOutput = () => {
    window.speechSynthesis?.cancel();
    setVoiceEnabled(false);
  };

  // ---------------- SCORE API ----------------

const fetchMatchScore = useCallback(async () => {
  const requestId = ++scoreRequestRef.current;

  try {
    const [firstResponse, secondResponse] = await Promise.all([
      fetch(`${API}/api/matches/demo/score?innings=1`, {
        headers: getHeaders(),
        cache: "no-store"
      }),
      fetch(`${API}/api/matches/demo/score?innings=2`, {
        headers: getHeaders(),
        cache: "no-store"
      })
    ]);

    if (!firstResponse.ok || !secondResponse.ok) {
      throw new Error("Unable to fetch match score.");
    }

    const [first, second] = await Promise.all([
      firstResponse.json(),
      secondResponse.json()
    ]);

    if (!activeRef.current) return;
    if (requestId !== scoreRequestRef.current) return;

    const firstComplete =
      Number(first.legalBalls) >= 120 ||
      Number(first.wickets) >= 10;

    const secondStarted = Number(second.legalBalls) > 0;

    const innings = firstComplete || secondStarted ? 2 : 1;
    const currentScore = innings === 1 ? first : second;

    const legalBalls = Number(currentScore.legalBalls || 0);
    const wickets = Number(currentScore.wickets || 0);

    const complete = legalBalls >= 120 || wickets >= 10;
    const nextOver = Math.floor((legalBalls + 5) / 6);

    setCurrentInnings(innings);
    setScore(currentScore);
    setNextEligibleOver(nextOver);
    setInningsComplete(complete);
    setApiError("");
    setLastUpdated(new Date());
    setLoading(false);

  } catch (error) {
    if (!activeRef.current) return;
    if (requestId !== scoreRequestRef.current) return;

    setApiError(error.message);
    setLoading(false);
  }
}, []);


  // ---------------- LEADERBOARD API ----------------

  const fetchLeaderboard = useCallback(async () => {
    try {
      const response = await fetch(
        `${API}/api/matches/demo/leaderboard`,
        {
          method: "GET",
          headers: { ...getHeaders(), "Cache-Control": "no-cache" },
          cache: "no-store"
        }
      );

      if (!response.ok) {
        throw new Error(`Leaderboard API error: ${response.status}`);
      }

      const data = await response.json();

      if (!activeRef.current) return;

      setLeaderboard(Array.isArray(data) ? data : []);
      setLeaderboardError("");
      setLeaderboardLoading(false);

    } catch (error) {
      if (!activeRef.current) return;

      setLeaderboardError(error.message);
      setLeaderboardLoading(false);
    } finally {
      setLeaderboardRefreshing(false);
    }
  }, []);

  const handleLeaderboardRefresh = async () => {
    setLeaderboardRefreshing(true);
    setLeaderboardError("");
    await fetchLeaderboard();
  };

  // ---------------- FAN CHAT API ----------------

  const fetchChatMessages = useCallback(async () => {
    setChatLoading(true);
    try {
      const response = await fetch(`${API}/api/matches/demo/chat`, {
        headers: getHeaders()
      });
      if (!response.ok) {
        throw new Error(`Chat API error: ${response.status}`);
      }
      const data = await response.json();
      if (activeRef.current) {
        setChatMessages(Array.isArray(data) ? data : []);
        setChatError("");
      }
    } catch (error) {
      if (activeRef.current) setChatError(error.message);
    } finally {
      if (activeRef.current) setChatLoading(false);
    }
  }, []);

  const sendChatMessage = async (event) => {
    event.preventDefault();
    const text = chatText.trim();
    if (!text || chatSending) return;

    setChatSending(true);
    setChatError("");
    setChatSuccess("");
    try {
      const response = await fetch(`${API}/api/matches/demo/chat`, {
        method: "POST",
        headers: getHeaders(),
        body: JSON.stringify({ text })
      });
      const data = await response.json();
      if (!response.ok) {
        throw new Error(data.message || `Chat API error: ${response.status}`);
      }
      setChatText("");
      setChatSuccess("Message sent successfully!");
      setChatMessages(previous => {
        if (previous.some(item => item.id === data.id)) return previous;
        return [...previous, data];
      });
    } catch (error) {
      setChatError(error.message);
    } finally {
      setChatSending(false);
    }
  };

  // ---------------- PREDICTION SUBMISSION ----------------

  const submitPrediction = async () => {
    if (!selectedBucket) {
      setPredictionError("Please select a prediction bucket.");
      return;
    }

    if (inningsComplete) {
      setPredictionError("This innings is already complete.");
      return;
    }

    if (submittedPrediction?.key === predictionKey) {
      setPredictionError("You have already submitted this prediction.");
      return;
    }

    setPredictionLoading(true);
    setPredictionError("");
    setPredictionMessage("");

    try {
      const response = await fetch(
        `${API}/api/matches/demo/predictions`,
        {
          method: "POST",
          headers: getHeaders(),
          body: JSON.stringify({
            innings: currentInnings,
            over: nextEligibleOver,
            bucket: selectedBucket
          })
        }
      );

      const data = await response.json();

      if (!response.ok) {
        throw new Error(data.message || "Prediction submission failed.");
      }

      setSubmittedPrediction({
        key: predictionKey,
        cycle: data.matchCycle,
        innings: data.innings,
        over: data.overNumber,
        bucket: data.bucket
      });

      setPredictionMessage(
        `Prediction submitted successfully for over ${nextEligibleOver + 1}!`
      );

      setSelectedBucket("");

      // Refresh leaderboard immediately after successful submission.
      await fetchLeaderboard();

    } catch (error) {
      setPredictionError(error.message);

      // If server says prediction already exists, show locked state.
      if (error.message.toLowerCase().includes("already predicted")) {
        setSubmittedPrediction({
          key: predictionKey,
          cycle: score.matchCycle,
          innings: currentInnings,
          over: nextEligibleOver,
          bucket: selectedBucket
        });
      }

    } finally {
      setPredictionLoading(false);
    }
  };

  // ---------------- WEBSOCKET ----------------

const connectWebSocket = () => {
  if (!activeRef.current) return;

  // Browser offline hai toh connection create mat karo.
  if (!navigator.onLine) {
    setConnectionStatus("DISCONNECTED");
    return;
  }

  const existing = socketRef.current;

  if (
    existing &&
    (existing.readyState === WebSocket.OPEN ||
      existing.readyState === WebSocket.CONNECTING)
  ) {
    return;
  }

  setConnectionStatus("CONNECTING");

  const socket = new WebSocket(
    `${WS}/ws?matchId=demo&since=${lastSeqRef.current}`
  );

  socketRef.current = socket;

  socket.onopen = () => {
    if (!activeRef.current) return;

    setConnectionStatus("CONNECTED");
    console.log("Krikbuzz WebSocket connected");
  };

  socket.onmessage = (event) => {
    try {
      const message = JSON.parse(event.data);

      if (message.type === "ball") {
        const ball = message.ball;
        if (!ball) return;

        const sequence = Number(message.seq);

        if (sequence <= lastSeqRef.current) return;

        lastSeqRef.current = sequence;

        // Notification.permission is the source of truth. Do not depend on
        // React state captured when the WebSocket was first connected.
        if (
          ball.wicket &&
          "Notification" in window &&
          Notification.permission === "granted" &&
          localStorage.getItem("krikbuzz_wicket_alerts") !== "off"
        ) {
          const notificationOptions = {
            body: ball.commentary || `Wicket in innings ${ball.innings || currentInnings} at over ${ball.overNumber ?? "—"}.`,
            icon: "/pwa-icon.svg",
            badge: "/pwa-icon.svg",
            tag: `krikbuzz-wicket-${message.seq}`,
            data: { url: "/" }
          };
          if ("serviceWorker" in navigator) {
            navigator.serviceWorker.getRegistration()
              .then(registration => registration
                ? registration.showNotification("WICKET! · Krikbuzz Live", notificationOptions)
                : new Notification("WICKET! · Krikbuzz Live", notificationOptions))
              .catch(error => {
                console.warn("Service-worker notification failed; trying page notification:", error);
                try { new Notification("WICKET! · Krikbuzz Live", notificationOptions); }
                catch (fallbackError) { console.warn("Wicket notification failed:", fallbackError); }
              });
          } else {
            try { new Notification("WICKET! · Krikbuzz Live", notificationOptions); }
            catch (error) { console.warn("Wicket notification failed:", error); }
          }
        }

        setCommentaries(previous => [
          {
            seq: sequence,
            overNumber: ball.overNumber,
            ballNumber: ball.ballNumber,
            runs: ball.runs,
            wicket: ball.wicket,
            commentary: ball.commentary || "Delivery received."
          },
          ...previous
        ].slice(0, 50));

        // Update the visible score from the same WebSocket delivery.
        // This avoids waiting for the next HTTP polling response.
        const ballRuns = Number(ball.runs || 0);
        const ballIsLegal = ball.legalDelivery !== false;
        const ballIsWicket = Boolean(ball.wicket);

        setCurrentInnings(Number(ball.innings || 1));
        setScore(previous => {
          const sameInnings =
            Number(previous.matchCycle) === Number(ball.matchCycle) &&
            Number(previous.innings || currentInnings) === Number(ball.innings || 1);

          if (!sameInnings) {
            // Innings/cycle transitions need an authoritative server snapshot.
            return previous;
          }

          const runs = Number(previous.runs || 0) + ballRuns;
          const wickets = Number(previous.wickets || 0) + (ballIsWicket ? 1 : 0);
          const legalBalls = Number(previous.legalBalls || 0) + (ballIsLegal ? 1 : 0);
          const overs = Math.floor(legalBalls / 6);
          const ballsInOver = legalBalls % 6;

          return {
            ...previous,
            runs,
            wickets,
            legalBalls,
            overs: `${overs}.${ballsInOver}`,
            runRate: legalBalls === 0 ? 0 : Math.round((runs * 6 / legalBalls) * 100) / 100
          };
        });

        // Reconcile innings/cycle changes against the database.
        if (
          Number(score.matchCycle) !== Number(ball.matchCycle) ||
          Number(score.innings || currentInnings) !== Number(ball.innings || 1)
        ) {
          fetchMatchScore();
        }
      }

      if (message.type === "commentary") {
        const sequence = Number(message.seq);

        setCommentaries(previous =>
          previous.map(item =>
            item.seq === sequence
              ? { ...item, commentary: message.commentary }
              : item
          )
        );
      }

      if (message.type === "chat") {
        setChatMessages(previous => {
          if (previous.some(item => item.id === message.id)) {
            return previous;
          }
          return [...previous, message];
        });
      }

    } catch (error) {
      console.error("WebSocket message error:", error);
    }
  };

  socket.onerror = () => {
    if (socketRef.current === socket) {
      setConnectionStatus(
        navigator.onLine ? "RECONNECTING" : "DISCONNECTED"
      );
    }
  };

  socket.onclose = () => {
    if (!activeRef.current || socketRef.current !== socket) return;

    if (!navigator.onLine) {
      setConnectionStatus("DISCONNECTED");
      return;
    }

    setConnectionStatus("RECONNECTING");

    reconnectTimerRef.current = setTimeout(() => {
      connectWebSocket();
    }, 2000);
  };
};


  // ---------------- INITIALIZE APPLICATION ----------------

  useEffect(() => {
    if (!isAuthenticated) {
      setLoading(false);
      return undefined;
    }

    activeRef.current = true;


const handleOffline = () => {
  setConnectionStatus("DISCONNECTED");
  clearTimeout(reconnectTimerRef.current);

  if (socketRef.current) {
    socketRef.current.close();
  }
};

const handleOnline = () => {
  console.log("Internet restored. Reconnecting...");
  connectWebSocket();
};

window.addEventListener("offline", handleOffline);
window.addEventListener("online", handleOnline);


    let scoreInterval;
    let leaderboardInterval;

    const initialize = async () => {
      if (!navigator.onLine) {
        setLoading(false);
        setApiError("");
        setConnectionStatus("DISCONNECTED");
        return;
      }

      try {
        const response = await fetch(
          `${API}/api/matches`,
          { headers: getHeaders() }
        );

        if (!response.ok) {
          throw new Error(`Match API error: ${response.status}`);
        }

        let matches = await response.json();
        let demo = matches.find(item => item.id === "demo");

        // Create the demo match once when a fresh production database is empty.
        if (!demo) {
          const createResponse = await fetch(`${API}/api/matches/demo`, {
            method: "POST",
            headers: getHeaders()
          });

          if (!createResponse.ok) {
            throw new Error(`Demo match initialization failed: ${createResponse.status}`);
          }

          demo = await createResponse.json();
        }

        if (!activeRef.current) return;

        setMatch(demo);

        await fetchMatchScore();

        // Restore saved delivery history before opening the live stream.
        const historyResponse = await fetch(
          `${API}/api/matches/demo/balls?since=0`,
          { headers: getHeaders(), cache: "no-store" }
        );

        if (!historyResponse.ok) {
          throw new Error("Unable to fetch match commentary history.");
        }

        const historyData = await historyResponse.json();
        const savedBalls = Array.isArray(historyData.balls)
          ? historyData.balls
          : [];

        if (!activeRef.current) return;

        const restoredCommentaries = savedBalls
          .map(ball => ({
            seq: Number(ball.seq),
            overNumber: ball.overNumber,
            ballNumber: ball.ballNumber,
            runs: ball.runs,
            wicket: ball.wicket,
            commentary: ball.commentary || "Delivery received."
          }))
          .sort((a, b) => b.seq - a.seq)
          .slice(0, 50);

        setCommentaries(restoredCommentaries);
        lastSeqRef.current = savedBalls.reduce(
          (latest, ball) => Math.max(latest, Number(ball.seq) || 0),
          0
        );

        // WebSocket now streams only deliveries newer than restored history.
        connectWebSocket();

        await fetchLeaderboard();
        await fetchChatMessages();

        scoreInterval = setInterval(fetchMatchScore, 3000);
        leaderboardInterval = setInterval(fetchLeaderboard, 5000);

      } catch (error) {
        if (!activeRef.current) return;

        setApiError(error.message);
        setLoading(false);
        setConnectionStatus("ERROR");
      }
    };

    initialize();

    return () => {
      activeRef.current = false;

      window.removeEventListener("offline", handleOffline);
      window.removeEventListener("online", handleOnline);

      clearInterval(scoreInterval);
      clearInterval(leaderboardInterval);
      clearTimeout(reconnectTimerRef.current);

      if (socketRef.current) {
        socketRef.current.onclose = null;
        socketRef.current.close();
      }
    };
  }, [fetchMatchScore, fetchLeaderboard, fetchChatMessages, isAuthenticated, isOffline]);

  // Reset prediction selection only when the target over changes.
  useEffect(() => {
    setSelectedBucket("");
    setPredictionError("");
    setPredictionMessage("");
    setSubmittedPrediction(null);
  }, [predictionKey]);

  // ---------------- NAVIGATION ----------------

  const navigation = [
    ["Live Matches", "◉"],
    ["Match AI", "✦"],
    ["Dashboard", "▤"],
    ["Predictions", "♧"],
    ["Leaderboard", "♛"],
    ["Fan Community", "☏"]
  ];

  const tabs = ["Commentary", "Scorecard", "Predictions", "Chat"];

  // ---------------- LEADERBOARD UI ----------------

  const renderLeaderboard = () => (
    <section className="panel">
      <div className="panel-header">
        <div>
          <h2>Leaderboard</h2>
          <p>Live prediction points and rankings.</p>
        </div>

        <button
          type="button"
          className="view-all"
          onClick={handleLeaderboardRefresh}
          disabled={leaderboardRefreshing}
          aria-label="Refresh leaderboard"
        >
          {leaderboardRefreshing ? "Refreshing..." : "Refresh ↻"}
        </button>
      </div>

      {leaderboardLoading ? (
        <p>Loading leaderboard...</p>
      ) : leaderboardError ? (
        <p className="error">{leaderboardError}</p>
      ) : leaderboard.length === 0 ? (
        <p>No predictions yet. Be the first!</p>
      ) : (
        leaderboard.map(player => (
          <div className="leader-row" key={player.userId}>
            <span className="rank">
              {String(player.rank).padStart(2, "0")}
            </span>

            <span className="leader-avatar">
              {player.name?.charAt(0).toUpperCase() || "U"}
            </span>

            <strong>{player.name}</strong>
            <b>{player.points} pts</b>
          </div>
        ))
      )}

      <p className="prediction-note">
        Leaderboard refreshes automatically every 5 seconds.
      </p>
    </section>
  );

  // ---------------- PREDICTIONS UI ----------------

  const renderPredictions = () => (
    <section className="panel">
      <h2>Match Predictions</h2>
      <p>Predict the total runs in the upcoming over.</p>

      <div className="prediction-info">
        <p>Match Cycle: {score.matchCycle}</p>
        <p>Current Innings: {currentInnings}</p>
        <p>Prediction Over: {nextEligibleOver + 1}</p>
      </div>

      {inningsComplete ? (
        <p>This innings is complete. Waiting for the next innings.</p>
      ) : submittedPrediction?.key === predictionKey ? (
        <div className="prediction-result">
          <p className="success">✓ Prediction submitted successfully!</p>
          <h3>{submittedPrediction.bucket}</h3>
          <p>
            Your prediction for over {submittedPrediction.over + 1} is locked.
          </p>
        </div>
      ) : (
        <>
          <div className="prediction-options">
            {["0-5", "6-10", "11+"].map(bucket => (
              <button
                key={bucket}
                disabled={predictionLoading}
                className={
                  selectedBucket === bucket ? "active-tab" : ""
                }
                onClick={() => {
                  setSelectedBucket(bucket);
                  setPredictionError("");
                  setPredictionMessage("");
                }}
              >
                {bucket}
              </button>
            ))}
          </div>

          <button
            className="submit-prediction"
            disabled={!selectedBucket || predictionLoading}
            onClick={submitPrediction}
          >
            {predictionLoading ? "Submitting..." : "Submit Prediction"}
          </button>
        </>
      )}

      {predictionMessage && (
        <p className="success">{predictionMessage}</p>
      )}

      {predictionError && (
        <p className="error">{predictionError}</p>
      )}

      <p className="prediction-note">
        Exact prediction: 10 points. Adjacent bucket: 3 points.
      </p>
    </section>
  );

  // ---------------- FAN CHAT UI ----------------

  const renderChat = () => (
    <section className="panel fan-chat">
      <div className="chat-heading">
        <div>
          <h3>Fan Community</h3>
          <p>Discuss every moment with cricket fans.</p>
        </div>
        <span className="live-pill"><i /> LIVE CHAT</span>
      </div>

      <div className="chat-messages" aria-live="polite" aria-relevant="additions">
        {chatLoading ? (
          <p>Loading messages...</p>
        ) : chatMessages.length === 0 ? (
          <div className="placeholder">
            <h3>No messages yet</h3>
            <p>Be the first fan to start the conversation!</p>
          </div>
        ) : (
          chatMessages.map((message, index) => (
            <div className="chat-message" key={message.id || `${message.userId}-${index}`}>
              <div className="chat-avatar">
                {message.name?.charAt(0).toUpperCase() || "U"}
              </div>
              <div className="chat-message-content">
                <div className="chat-message-meta">
                  <strong>{message.name || "Cricket Fan"}</strong>
                  <small>
                    {message.createdAt
                      ? new Date(message.createdAt).toLocaleTimeString()
                      : ""}
                  </small>
                </div>
                <p>{message.text}</p>
              </div>
            </div>
          ))
        )}
        <div ref={chatEndRef} />
      </div>

      {chatError && <p className="error" role="alert">{chatError}</p>}
      {chatSuccess && <p className="success" role="status">{chatSuccess}</p>}

      <form className="chat-input-form" onSubmit={sendChatMessage}>
        <input
          type="text"
          value={chatText}
          onChange={event => setChatText(event.target.value)}
          placeholder="Write a message..."
          maxLength={500}
          aria-label="Write a chat message"
        />
        <button type="submit" disabled={!chatText.trim() || chatSending}>
          {chatSending ? "Sending..." : "Send ➤"}
        </button>
      </form>
      <p className="prediction-note">Messages are checked by AI moderation. Maximum 5 messages per 10 seconds.</p>
    </section>
  );

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [chatMessages]);

  // ---------------- LIVE MATCH PAGE ----------------

  const renderLiveMatches = () => (
    <div className="live-dashboard">
      <section className="match-overview-column">
        <section className="match-banner">
          <div className="match-heading">
            <span className="live-label"><i /> LIVE MATCH</span>
            <span className="match-format">T20 INTERNATIONAL · DEMO</span>
          </div>

          <div className="teams">
            <div className="team">
              <div className="flag">🇮🇳</div>
              <h2>IND</h2>
              <small>{match?.teamA || "India"}</small>
            </div>

            <div className="score">
              {loading ? (
                <h1>—<span>/—</span></h1>
              ) : (
                <h1>{score.runs}<span>/{score.wickets}</span></h1>
              )}
              <p>{score.overs} Overs</p>
              <span className="target">INNINGS {currentInnings}</span>
            </div>

            <div className="team">
              <div className="flag">🇦🇺</div>
              <h2>AUS</h2>
              <small>{match?.teamB || "Australia"}</small>
            </div>
          </div>

          <div className="match-result">
            <span>⌖ {match?.venue || "Demo Cricket Stadium"}</span>
            <span>{match?.status || "LIVE"}</span>
          </div>
          {apiError && <p className="error">{apiError}</p>}
        </section>

        <section className="stats-grid">
          <div className="stat-card">
            <span className="stat-icon">↗</span>
            <small>RUN RATE</small>
            <h2>{score.runRate}</h2>
            <span>Current rate</span>
          </div>
          <div className="stat-card">
            <span className="stat-icon">◷</span>
            <small>LEGAL BALLS</small>
            <h2>{score.legalBalls}</h2>
            <span>Deliveries</span>
          </div>
          <div className="stat-card">
            <span className="stat-icon">✕</span>
            <small>WICKETS</small>
            <h2>{score.wickets}/10</h2>
            <span>Fallen</span>
          </div>
          <div className="stat-card">
            <span className="stat-icon">◉</span>
            <small>OVERS</small>
            <h2>{score.overs}</h2>
            <span>Current innings</span>
          </div>
        </section>

        <section className="panel recent-balls-panel">
          <div className="section-heading">
            <div>
              <span className="eyebrow">BALL BY BALL</span>
              <h3>Recent deliveries</h3>
            </div>
            <span className="live-mini"><i /> LIVE</span>
          </div>
          {commentaries.length ? (
            <div className="recent-balls">
              {commentaries.slice(0, 8).reverse().map(item => (
                <div className="recent-ball" key={item.seq} title={item.commentary}>
                  <small>{item.overNumber}.{item.ballNumber}</small>
                  <b className={item.wicket ? "wicket" : Number(item.runs) === 4 || Number(item.runs) === 6 ? "boundary" : ""}>
                    {item.wicket ? "W" : item.runs}
                  </b>
                </div>
              ))}
            </div>
          ) : (
            <p className="muted-copy">The latest deliveries will appear here.</p>
          )}
          <div className="recent-balls-foot">
            <span>Match cycle {score.matchCycle}</span>
            <span>{connectionStatus === "CONNECTED" ? "Live connection active" : connectionStatus}</span>
          </div>
        </section>

        <section className="panel quick-prediction-panel">
          <div className="section-heading">
            <div>
              <span className="eyebrow">FAN ZONE</span>
              <h3>Over prediction</h3>
            </div>
            <span className="prediction-over">OVER {nextEligibleOver + 1}</span>
          </div>
          <p>Predict how many runs will be scored in the upcoming over.</p>
          {inningsComplete ? (
            <p className="muted-copy">This innings is complete.</p>
          ) : submittedPrediction?.key === predictionKey ? (
            <div className="prediction-result">
              <strong>✓ Prediction locked</strong>
              <span>{submittedPrediction.bucket} runs</span>
            </div>
          ) : (
            <>
              <div className="prediction-options">
                {["0-5", "6-10", "11+"].map(bucket => (
                  <button
                    key={bucket}
                    disabled={predictionLoading}
                    className={selectedBucket === bucket ? "active-tab" : ""}
                    onClick={() => {
                      setSelectedBucket(bucket);
                      setPredictionError("");
                      setPredictionMessage("");
                    }}
                  >
                    {bucket}
                  </button>
                ))}
              </div>
              <button
                className="submit-prediction"
                disabled={!selectedBucket || predictionLoading}
                onClick={submitPrediction}
              >
                {predictionLoading ? "Submitting..." : "Lock prediction"}
              </button>
            </>
          )}
          {predictionMessage && <p className="success">{predictionMessage}</p>}
          {predictionError && <p className="error">{predictionError}</p>}
        </section>
      </section>

      <section className="panel commentary-panel">
        <div className="panel-header match-centre-heading">
          <div>
            <span className="eyebrow">LIVE COVERAGE</span>
            <h2>Match centre</h2>
            <p>Every ball. Every moment.</p>
          </div>
          <span className="live-mini"><i /> LIVE</span>
        </div>

        <div className="connection-status">
          <span className={connectionStatus === "CONNECTED" ? "connection-dot connected" : "connection-dot disconnected"} />
          WebSocket · {connectionStatus}
        </div>

        <div className="tabs">
          {tabs.map(tab => (
            <button
              key={tab}
              className={activeTab === tab ? "tab active-tab" : "tab"}
              onClick={() => setActiveTab(tab)}
            >
              {tab}
            </button>
          ))}
        </div>

        {activeTab === "Commentary" && (
          <div className="commentary-feed">
            {commentaries.length === 0 ? (
              <div className="placeholder">
                <div className="empty-ball">🏏</div>
                <h3>Waiting for the next ball</h3>
                <p>Live commentary will appear here automatically.</p>
              </div>
            ) : (
              commentaries.map(item => (
                <div className="commentary-item" key={item.seq}>
                  <div className="ball-info">
                    <small>OVER</small>
                    <strong>{item.overNumber}.{item.ballNumber}</strong>
                  </div>
                  <div className={item.wicket ? "ball-runs wicket" : Number(item.runs) === 4 || Number(item.runs) === 6 ? "ball-runs boundary" : "ball-runs"}>
                    {item.wicket ? "W" : item.runs}
                  </div>
                  <div className="commentary-text">
                    <p>{item.commentary}</p>
                    <small>DELIVERY #{item.seq}</small>
                  </div>
                </div>
              ))
            )}
          </div>
        )}

        {activeTab === "Scorecard" && (
          <div className="scorecard-view">
            <div className="scorecard-summary">
              <span>INDIA · INNINGS {currentInnings}</span>
              <strong>{score.runs}/{score.wickets}</strong>
              <small>{score.overs} overs · RR {score.runRate}</small>
            </div>
            <div className="scorecard-line"><span>Legal deliveries</span><b>{score.legalBalls}</b></div>
            <div className="scorecard-line"><span>Wickets fallen</span><b>{score.wickets} / 10</b></div>
            <div className="scorecard-line"><span>Run rate</span><b>{score.runRate}</b></div>
            <p className="muted-copy">Detailed batter and bowler statistics are not available in the current demo feed.</p>
          </div>
        )}

        {activeTab === "Predictions" && renderPredictions()}
        {activeTab === "Chat" && renderChat()}
      </section>

      <aside className="right-column">
        <section id="match-ai-panel" className="panel ai-panel">
          <div className="ai-heading">
            <div className="ai-brand-mark">✦</div>
            <div><h3>Match AI</h3><small>Your live cricket companion</small></div>
            <span className="ai-status"><i /> {isOffline ? "OFFLINE · SAVED SCORE" : "ONLINE"}</span>
          </div>
          <p className="ai-intro">Ask about the live score, run rate, innings and match situation.</p>
          {aiMessages.length === 0 && (
            <div className="ai-suggestions">
              <p>QUICK QUESTIONS</p>
              {["Who is winning this match?", "Explain the current run rate", "What is the current score?"].map(question => (
                <button type="button" key={question} onClick={() => askMatchAI(null, question)}>
                  <span>{question}</span><b>↗</b>
                </button>
              ))}
            </div>
          )}
          <div className="ai-conversation" aria-live="polite">
            {aiMessages.map((message, index) => (
              <div className={`ai-message ${message.role}`} key={`${message.role}-${index}`}>
                <span className="ai-message-avatar">{message.role === "user" ? (currentUser?.name || "Y").charAt(0).toUpperCase() : "✦"}</span>
                <div className="ai-message-body">
                  <strong>{message.role === "user" ? "YOU" : "MATCH AI"}</strong>
                  <p>{message.text}</p>
                  {message.source && <small>Source: {message.source === "gemini" ? "Gemini AI" : "Match data"}</small>}
                </div>
              </div>
            ))}
            {aiLoading && <div className="ai-thinking"><span /> Match AI is thinking...</div>}
          </div>
          {aiError && <p className="error" role="alert">{aiError}</p>}
          <form className={`ai-input-form${voiceListening ? " is-listening" : ""}`} onSubmit={askMatchAI}>
            <input
              value={aiQuestion}
              onChange={event => setAiQuestion(event.target.value)}
              placeholder={voiceListening ? "Listening… tap the mic to send" : "Ask Match AI..."}
              maxLength={500}
              aria-label="Ask Match AI"
              disabled={voiceListening}
            />
            <button
              type="button"
              className={`ai-mic-button${voiceListening ? " recording" : ""}`}
              onClick={startVoiceQuestion}
              disabled={aiLoading || voiceListening}
              aria-label="Start voice recording"
              title={voiceListening ? "Listening — sends automatically after 3 seconds of silence" : "Tap to record"}
            >{voiceListening ? "●" : "🎙"}</button>
            <button type="submit" disabled={!aiQuestion.trim() || aiLoading || voiceListening} aria-label="Send question">{aiLoading ? "…" : "➤"}</button>
          </form>
          <div className="ai-voice-controls">
            <button type="button" className="view-all" onClick={() => {
              const next = !voiceEnabled;
              setVoiceEnabled(next);
              if (!next) window.speechSynthesis?.cancel();
            }}>
              {voiceEnabled ? "🔊 Voice answers on" : "🔇 Voice answers off"}
            </button>
            <button type="button" className="view-all" onClick={stopVoiceOutput}>Stop speaking</button>
          </div>
          <small className="ai-disclaimer">Ask by voice using your microphone. Match AI answers can be read aloud. Voice input availability depends on browser support and microphone permission.</small>
        </section>

        <section className="panel leaderboard-panel">
          <div className="section-heading">
            <div>
              <span className="eyebrow">COMMUNITY</span>
              <h3>Top fans</h3>
            </div>
            <button className="view-all" onClick={() => setActivePage("Leaderboard")}>Full table ↗</button>
          </div>
          {leaderboardLoading ? (
            <p className="muted-copy">Loading leaderboard...</p>
          ) : leaderboardError ? (
            <p className="error">{leaderboardError}</p>
          ) : leaderboard.length === 0 ? (
            <p className="muted-copy">No predictions yet. Be the first!</p>
          ) : (
            leaderboard.slice(0, 5).map(player => (
              <div className="leader-row" key={player.userId}>
                <span className={`rank rank-${player.rank}`}>{String(player.rank).padStart(2, "0")}</span>
                <span className="leader-avatar">{player.name?.charAt(0).toUpperCase() || "U"}</span>
                <strong>{player.name}</strong>
                <b>{player.points} pts</b>
              </div>
            ))
          )}
          <p className="prediction-note">Rankings refresh automatically every 5 seconds.</p>
        </section>

        <section className="panel match-status-panel">
          <span className="eyebrow">CONNECTION</span>
          <div className="status-line">
            <span className={connectionStatus === "CONNECTED" ? "connection-dot connected" : "connection-dot disconnected"} />
            <strong>{connectionStatus}</strong>
          </div>
          <p>Live score updates are streamed from the Krikbuzz match server.</p>
          <div className="status-divider" />
          <div className="status-meta"><span>Last score sync</span><b>{lastUpdated ? lastUpdated.toLocaleTimeString() : "Waiting..."}</b></div>
        </section>
      </aside>
    </div>
  );

  // ---------------- PAGE ROUTING ----------------

  const renderPage = () => {
    switch (activePage) {
      case "Live Matches":
        return renderLiveMatches();

      case "Match AI":
        return renderLiveMatches();


case "Dashboard":
  return (
    <section className="panel dashboard-panel">
      <span className="eyebrow">MATCH OVERVIEW</span>
      <h2>Dashboard</h2>
      <p>Everything happening in your live match, at a glance.</p>

      <div className="dashboard-live-strip">
        <span className="dashboard-live-indicator">
          <i /> LIVE MATCH
        </span>
        <small>India vs Australia · T20 Demo</small>
      </div>

      <div className="stats-grid dashboard-stats-grid">
        <div className="stat-card">
          <small>LIVE SCORE</small>
          <h2>{score.runs}/{score.wickets}</h2>
          <span>India</span>
        </div>

        <div className="stat-card">
          <small>OVERS</small>
          <h2>{score.overs}</h2>
          <span>Current innings</span>
        </div>

        <div className="stat-card">
          <small>RUN RATE</small>
          <h2>{score.runRate}</h2>
          <span>Runs per over</span>
        </div>
      </div>

      <div className="dashboard-info-card">
        <h3>Match at a glance</h3>

        <div className="dashboard-info-row">
          <span>Current innings</span>
          <strong>Innings {currentInnings}</strong>
        </div>

        <div className="dashboard-info-row">
          <span>Wickets fallen</span>
          <strong>{score.wickets} / 10</strong>
        </div>

        <div className="dashboard-info-row">
          <span>Legal deliveries</span>
          <strong>{score.legalBalls}</strong>
        </div>

        <div className="dashboard-info-row">
          <span>Next prediction over</span>
          <strong>{nextEligibleOver + 1}</strong>
        </div>

        <div className="dashboard-info-row">
          <span>Venue</span>
          <strong>{match?.venue || "Demo Cricket Stadium"}</strong>
        </div>

        <div className="dashboard-info-row">
          <span>WebSocket</span>
          <strong>{connectionStatus}</strong>
        </div>
      </div>

      <p className="dashboard-footer-note">
        Match statistics update automatically as new deliveries arrive.
      </p>
    </section>
  );


      case "Predictions":
        return renderPredictions();

      case "Leaderboard":
        return renderLeaderboard();

      case "Fan Community":
        return renderChat();

      default:
        return renderLiveMatches();
    }
  };

  // ---------------- MAIN UI ----------------

  if (!isAuthenticated && isOffline && offlineSnapshot?.score) {
    return (
      <main style={{
        minHeight: "100vh", padding: 24, background: "#080e13",
        color: "#f4f5f7", fontFamily: "Inter, sans-serif"
      }}>
        <section style={{
          maxWidth: 560, margin: "8vh auto", padding: 28, borderRadius: 18,
          background: "#111a29", border: "1px solid #34435a"
        }}>
          <div style={{ color: "#36dfa2", fontWeight: 800, letterSpacing: 1 }}>KRIKBUZZ LIVE</div>
          <p style={{ color: "#f4d58d", fontSize: 13, margin: "18px 0 8px" }}>● OFFLINE · LAST SAVED SCORE</p>
          <h1 style={{ margin: "0 0 8px", fontSize: 22 }}>Saved match scorecard</h1>
          <p style={{ color: "#94a3b8", margin: "0 0 24px" }}>
            {offlineSnapshot.match?.venue || "Demo Cricket Stadium"}
          </p>
          <div style={{ fontSize: 42, fontWeight: 800, letterSpacing: -1 }}>
            {offlineSnapshot.score.runs}/{offlineSnapshot.score.wickets}
          </div>
          <p style={{ color: "#cbd5e1", margin: "4px 0 18px" }}>
            India · Innings {offlineSnapshot.currentInnings || 1}
          </p>
          <div style={{ color: "#cbd5e1", display: "flex", justifyContent: "space-between", gap: 12 }}>
            <span>{offlineSnapshot.score.overs} overs</span>
            <span>RR {offlineSnapshot.score.runRate}</span>
            <span>{offlineSnapshot.score.legalBalls} legal balls</span>
          </div>
          <p style={{ color: "#94a3b8", fontSize: 12, marginTop: 22 }}>
            Last saved: {offlineSnapshot.savedAt ? new Date(offlineSnapshot.savedAt).toLocaleString() : "Time unavailable"}.
            Reconnect to the internet and sign in to resume live updates.
          </p>
        </section>
      </main>
    );
  }

  if (!isAuthenticated) {
    return (
      <main style={{
        minHeight: "100vh", display: "grid", placeItems: "center",
        padding: 24, background: "radial-gradient(circle at top, #173b38 0%, #090d16 48%)",
        color: "#f4f5f7", fontFamily: "Inter, sans-serif"
      }}>
        <section style={{
          width: "100%", maxWidth: 440, padding: 32, borderRadius: 18,
          background: "#111a29", border: "1px solid #263449",
          boxShadow: "0 24px 80px rgba(0,0,0,.35)"
        }}>
          <div style={{ display: "flex", alignItems: "center", gap: 12, marginBottom: 28 }}>
            <div style={{ width: 42, height: 42, borderRadius: 12, display: "grid", placeItems: "center", background: "#16b978", color: "#06130d", fontWeight: 900, fontSize: 22 }}>K</div>
            <div style={{ fontWeight: 800, letterSpacing: 1 }}>KRIKBUZZ <span style={{ color: "#20c98b" }}>LIVE</span></div>
          </div>

          <h1 style={{ margin: "0 0 8px", fontSize: 25 }}>
            {authMode === "login" ? "Welcome back" : "Create your account"}
          </h1>
          <p style={{ color: "#94a3b8", margin: "0 0 24px", fontSize: 14 }}>
            {authMode === "login" ? "Sign in to follow the match and join the fans." : "Join Krikbuzz Live and experience every ball together."}
          </p>

          <form onSubmit={submitAuth} style={{ display: "grid", gap: 14 }}>
            {authMode === "signup" && (
              <label style={{ display: "grid", gap: 7, color: "#cbd5e1", fontSize: 13 }}>
                Full name
                <input value={authName} onChange={e => setAuthName(e.target.value)} placeholder="Your name" autoComplete="name" required style={authInputStyle} />
              </label>
            )}
            <label style={{ display: "grid", gap: 7, color: "#cbd5e1", fontSize: 13 }}>
              Email
              <input type="email" value={authEmail} onChange={e => setAuthEmail(e.target.value)} placeholder="you@example.com" autoComplete="email" required style={authInputStyle} />
            </label>
            <label style={{ display: "grid", gap: 7, color: "#cbd5e1", fontSize: 13 }}>
              Password
              <div style={{ position: "relative", width: "100%" }}>
                <input
                  type={showAuthPassword ? "text" : "password"}
                  value={authPassword}
                  onChange={e => setAuthPassword(e.target.value)}
                  placeholder="Enter password"
                  autoComplete={authMode === "login" ? "current-password" : "new-password"}
                  required
                  minLength={6}
                  style={{ ...authInputStyle, paddingRight: 76 }}
                />
                <button
                  type="button"
                  onClick={() => setShowAuthPassword(visible => !visible)}
                  aria-label={showAuthPassword ? "Hide password" : "Show password"}
                  aria-pressed={showAuthPassword}
                  style={{
                    position: "absolute", right: 10, top: "50%", transform: "translateY(-50%)",
                    border: 0, padding: "5px 3px", background: "transparent",
                    color: "#36dfa2", fontSize: 12, fontWeight: 700, cursor: "pointer"
                  }}
                >
                  {showAuthPassword ? "Hide" : "Show"}
                </button>
              </div>
            </label>

            {authError && <p role="alert" style={{ margin: 0, color: "#f87171", fontSize: 13 }}>{authError}</p>}

            <button type="submit" disabled={authLoading} style={{
              marginTop: 6, padding: 13, border: 0, borderRadius: 9,
              background: "#16b978", color: "#062b24", fontWeight: 800,
              cursor: authLoading ? "wait" : "pointer", opacity: authLoading ? .65 : 1
            }}>
              {authLoading ? "Please wait..." : authMode === "login" ? "Login" : "Create account"}
            </button>
          </form>

          <p style={{ color: "#94a3b8", textAlign: "center", fontSize: 13, margin: "22px 0 0" }}>
            {authMode === "login" ? "New to Krikbuzz Live? " : "Already have an account? "}
            <button type="button" onClick={() => { setAuthMode(authMode === "login" ? "signup" : "login"); setAuthError(""); }} style={{ border: 0, padding: 0, background: "transparent", color: "#36dfa2", fontWeight: 700, cursor: "pointer" }}>
              {authMode === "login" ? "Sign up" : "Login"}
            </button>
          </p>
        </section>
      </main>
    );
  }

  return (
    <div className="app">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-icon">K</div>
          <span>
            KRIKBUZZ <span className="brand-light">LIVE</span>
          </span>
        </div>

        <p className="nav-label">MENU</p>

        <nav>
          {navigation.map(([page, icon]) => (
            <button
              key={page}
              className={activePage === page ? "nav-item active" : "nav-item"}
              onClick={() => {
                if (page === "Match AI") {
                  setActivePage("Match AI");
                  window.setTimeout(() => document.getElementById("match-ai-panel")?.scrollIntoView({ behavior: "smooth", block: "start" }), 120);
                } else {
                  setActivePage(page);
                }
              }}
            >
              {icon} <span>{page}</span>
            </button>
          ))}
        </nav>

        <div className="sidebar-bottom">
          <div className="profile-avatar">{(currentUser?.name || currentUser?.email || "R").charAt(0).toUpperCase()}</div>

          <div>
            <strong>{currentUser?.name || currentUser?.email || "Cricket Fan"}</strong>
            <small>Signed in</small>
          </div>
        </div>
      </aside>

      <main className="main">
        {isOffline && (
          <div role="status" aria-live="polite" style={{
            margin: "0 0 16px", padding: "12px 16px", borderRadius: 10,
            border: "1px solid #8b6b32", background: "rgba(139,107,50,.14)",
            color: "#f4d58d", fontSize: 13
          }}>
            You’re offline. Showing the last saved scorecard; live scores, predictions, chat and Match AI will resume when internet returns.
          </div>
        )}

        <header className="topbar">
          <div>
            <span className="breadcrumb">
              MATCH CENTRE / {activePage.toUpperCase()}
            </span>

            <h2>{activePage}</h2>
          </div>

          <div className="top-actions">
            <span className="live-pill"><i /> LIVE</span>
            <button type="button" className="view-all" onClick={enableWicketAlerts} title="Enable browser notifications for wickets">
              {wicketAlertsEnabled ? "🔔 Alerts on · Turn off" : "🔔 Enable wicket alerts"}
            </button>
            <div className="profile-wrap">
              <button type="button" className="profile-trigger" onClick={() => setProfileOpen(open => !open)} aria-expanded={profileOpen} aria-label="Open account menu">
                <span className="user-avatar">{(currentUser?.name || currentUser?.email || "R").charAt(0).toUpperCase()}</span>
                <span className="profile-trigger-copy"><strong>{currentUser?.name || "Cricket Fan"}</strong><small>My account</small></span>
                <span className="profile-chevron">⌄</span>
              </button>
              {profileOpen && <>
                <button className="profile-dismiss" aria-label="Close account menu" onClick={() => setProfileOpen(false)} />
                <div className="profile-menu">
                  <div className="profile-menu-head"><span className="profile-menu-avatar">{(currentUser?.name || currentUser?.email || "R").charAt(0).toUpperCase()}</span><div><strong>{currentUser?.name || "Cricket Fan"}</strong><small>{currentUser?.email || "Email not available"}</small></div></div>
                  <div className="profile-menu-details"><span>ACCOUNT DETAILS</span><p><b>Name</b><span>{currentUser?.name || "Not provided"}</span></p><p><b>Email</b><span>{currentUser?.email || "Not available"}</span></p></div>
                  <button type="button" className="profile-logout" onClick={logout}>↪ Sign out</button>
                </div>
              </>}
            </div>
          </div>
        </header>

        {wicketAlertMessage && <p role="status" className="muted-copy" style={{ margin: "0 0 12px" }}>{wicketAlertMessage}</p>}
        {renderPage()}

        <footer>
          <span>© 2026 KRIKBUZZ LIVE</span>
          <span>MADE FOR CRICKET FANS ❤️</span>
        </footer>

        <div className="update-time">
          {lastUpdated
            ? `Last updated: ${lastUpdated.toLocaleTimeString()}`
            : "Waiting for live data..."}
        </div>
      </main>
    </div>
  );
}

export default App;
