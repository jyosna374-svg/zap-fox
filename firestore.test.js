const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_sender_123";
const BOB_UID = "bob_receiver_456";
const VALID_KEY = "482910";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validDropPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    senderUid: uid,
    senderName: "Pixel 9 Pro",
    fileName: "vacation_bundle.zip",
    mimeType: "application/zip",
    totalBytes: 102400,
    totalChunks: 1,
    status: "UPLOADING",
    cryptoSaltBase64: "AAAAAAAAAAAAAAAAAAAAAA==",
    passphraseLocked: false,
    bundledZip: true,
    partyMode: false,
    dataSaverApplied: false,
    privacyScrubbed: true,
    itemCount: 3,
    savedBytes: 0,
    claimCount: 0,
    expiresAtMillis: Date.now() + 600000,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validChunkPayload(uid, index = 0) {
  return {
    senderUid: uid,
    chunkIndex: index,
    ivBase64: "MTIzNDU2Nzg5MDEy",
    ciphertextBase64: "ZW5jcnlwdGVkX3BheWxvYWQ=",
    plainLength: 1024,
    createdAt: new Date(Date.now() - 1000),
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or write cloud_drops", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertFails(unauthDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID)));
});

test("Sender creates drop, uploads encrypted chunk, marks READY, and recipient claims it", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Create drop
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID))
  );

  // Upload chunk
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(validChunkPayload(ALICE_UID, 0))
  );

  // Mark READY
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Recipient gets drop & chunk by exact key
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Recipient cannot list chunks or list all drops
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").get());
  await assertFails(bobDb.collection("cloud_drops").get());

  // Recipient claims single-use drop
  await assertSucceeds(
    bobDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "CLAIMED",
      claimedByUid: BOB_UID,
      claimCount: 1,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Second claim fails once CLAIMED
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "CLAIMED",
      claimedByUid: BOB_UID,
      claimCount: 2,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Party Mode allows multiple claims while staying READY, and sender list query is scoped", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID, { partyMode: true }))
  );
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob claims party drop -> stays READY
  await assertSucceeds(
    bobDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      claimedByUid: BOB_UID,
      claimCount: 1,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Alice can list her own drops
  await assertSucceeds(aliceDb.collection("cloud_drops").where("senderUid", "==", ALICE_UID).get());
  // Bob cannot list Alice's drops
  await assertFails(bobDb.collection("cloud_drops").where("senderUid", "==", ALICE_UID).get());
});

test("Red team guards: invalid dropKey, ghost fields, future timestamps, and cross-user tampering fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Bad drop key format
  await assertFails(aliceDb.collection("cloud_drops").doc("abc123").set(validDropPayload(ALICE_UID)));

  // Ghost field rejected
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID, { isAdmin: true }))
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Valid create, then Bob tries to delete or spoof chunk upload
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID)));
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).delete());
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(validChunkPayload(BOB_UID, 0))
  );
});
