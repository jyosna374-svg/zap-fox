const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const firebase = require("firebase/compat/app");
require("firebase/compat/firestore");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_sender_123";
const BOB_UID = "bob_receiver_456";
const CHARLIE_UID = "charlie_receiver_789";
const VALID_KEY = "482910";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function serverTs() {
  return firebase.firestore.FieldValue.serverTimestamp();
}

function validDropPayload(uid, overrides = {}) {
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
    createdAt: serverTs(),
    updatedAt: serverTs(),
    ...overrides,
  };
}

function validChunkPayload(uid, dropCreatedAt, index = 0, overrides = {}) {
  return {
    senderUid: uid,
    dropCreatedAt,
    chunkIndex: index,
    ivBase64: "MTIzNDU2Nzg5MDEy",
    ciphertextBase64: "A".repeat(1388),
    plainLength: 1024,
    createdAt: serverTs(),
    ...overrides,
  };
}

async function getCreatedAt(db, dropKey) {
  const snap = await db.collection("cloud_drops").doc(dropKey).get();
  return snap.data().createdAt;
}

async function atomicClaim(db, dropKey, claimerUid, senderUid, dropCreatedAt, nextStatus, nextClaimCount) {
  const dropRef = db.collection("cloud_drops").doc(dropKey);
  const claimRef = dropRef.collection("claims").doc(claimerUid);
  const batch = db.batch();
  batch.update(dropRef, {
    status: nextStatus,
    claimedByUid: claimerUid,
    claimCount: nextClaimCount,
    updatedAt: serverTs(),
  });
  batch.set(claimRef, {
    claimerUid,
    senderUid,
    dropCreatedAt,
    claimedAt: serverTs(),
  });
  return batch.commit();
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

test("Sender creates drop, uploads encrypted chunk, marks READY, and recipient atomically claims before reading chunk", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  // Create drop
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID))
  );
  const dropCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);

  // Non-sender cannot read drop metadata while UPLOADING
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).get());

  // Upload chunk bound to dropCreatedAt
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0)
    )
  );

  // Active chunk cannot be overwritten once created
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0)
    )
  );

  // Mark READY
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: serverTs(),
    })
  );

  // Recipient can inspect READY drop metadata, but cannot read chunks before claiming
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Recipient cannot list chunks, claims, or all drops
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").get());
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").get());
  await assertFails(bobDb.collection("cloud_drops").get());

  // Non-atomic claim update without /claims/{uid} doc fails
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "CLAIMED",
      claimedByUid: BOB_UID,
      claimCount: 1,
      updatedAt: serverTs(),
    })
  );

  // Standalone /claims/{uid} create without parent update fails
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(BOB_UID).set({
      claimerUid: BOB_UID,
      senderUid: ALICE_UID,
      dropCreatedAt,
      claimedAt: serverTs(),
    })
  );

  // Atomic claim succeeds -> drop moves to CLAIMED
  await assertSucceeds(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, dropCreatedAt, "CLAIMED", 1));

  // Claimer can read drop, own claim doc, and encrypted chunk while unexpired
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(BOB_UID).get());
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Unrelated third party cannot read CLAIMED drop metadata, Bob's claim doc, or chunks
  await assertFails(charlieDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertFails(charlieDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(BOB_UID).get());
  await assertFails(charlieDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Sender can read Bob's claim doc
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(BOB_UID).get());

  // Second claim fails once CLAIMED
  await assertFails(atomicClaim(charlieDb, VALID_KEY, CHARLIE_UID, ALICE_UID, dropCreatedAt, "CLAIMED", 2));
});

test("Party Mode enforces unique claimers, blocks A-B-A-B alternating claims, allows sender list/cleanup, and closes on 10th claim", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID, { partyMode: true }))
  );
  const dropCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);

  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0)
    )
  );
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: serverTs(),
    })
  );

  // Bob claims slot 1 -> stays READY
  await assertSucceeds(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, dropCreatedAt, "READY", 1));
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Bob back-to-back claim fails
  await assertFails(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, dropCreatedAt, "READY", 2));

  // Charlie claims slot 2 -> stays READY
  await assertSucceeds(atomicClaim(charlieDb, VALID_KEY, CHARLIE_UID, ALICE_UID, dropCreatedAt, "READY", 2));

  // Bob A-B-A-B alternating re-claim fails because active /claims/{BOB_UID} exists for this dropCreatedAt
  await assertFails(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, dropCreatedAt, "READY", 3));

  // Sender can list own drops and list /claims for cleanup via senderUid filter; non-senders cannot
  await assertSucceeds(aliceDb.collection("cloud_drops").where("senderUid", "==", ALICE_UID).get());
  await assertFails(bobDb.collection("cloud_drops").where("senderUid", "==", ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").where("senderUid", "==", ALICE_UID).get()
  );
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").where("senderUid", "==", ALICE_UID).get()
  );

  // Sender deletes parent drop first, then lists/cleans up orphaned claim docs using senderUid
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).delete());
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").where("senderUid", "==", ALICE_UID).get()
  );
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(BOB_UID).delete());
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(CHARLIE_UID).delete());

  // Seed drop at claimCount = 9 to verify the 10th Party Mode claim must transition to CLAIMED
  const finalPartyKey = "849201";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("cloud_drops").doc(finalPartyKey).set(
      validDropPayload(ALICE_UID, {
        partyMode: true,
        status: "READY",
        claimCount: 9,
        claimedByUid: "prev_claimer_9",
      })
    );
  });
  const finalCreatedAt = await getCreatedAt(aliceDb, finalPartyKey);

  // 10th claim trying to stay READY is blocked
  await assertFails(atomicClaim(bobDb, finalPartyKey, BOB_UID, ALICE_UID, finalCreatedAt, "READY", 10));

  // 10th claim transitioning to CLAIMED succeeds
  await assertSucceeds(atomicClaim(bobDb, finalPartyKey, BOB_UID, ALICE_UID, finalCreatedAt, "CLAIMED", 10));
});

test("6-digit dropKey reuse isolation: stale chunks/claims from deleted prior drop cannot bleed into new drop and can be overwritten", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  // Alice creates a drop, uploads chunk_0, marks READY, Bob claims it, then Alice deletes only the parent doc
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID))
  );
  const aliceCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, aliceCreatedAt, 0)
    )
  );
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({ status: "READY", updatedAt: serverTs() })
  );
  await assertSucceeds(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, aliceCreatedAt, "CLAIMED", 1));
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).delete());

  // Orphaned chunk can still be read/deleted by Alice, but NOT by Bob
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Charlie reuses the same 6-digit dropKey for a brand-new drop
  await assertSucceeds(
    charlieDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(CHARLIE_UID))
  );
  const charlieCreatedAt = await getCreatedAt(charlieDb, VALID_KEY);

  // Stale Alice chunk cannot be read by Charlie or Bob under Charlie's new drop
  await assertFails(charlieDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Charlie cannot get/list Bob's stale claim from Alice's deleted drop; Alice can still list her orphan claim
  await assertFails(charlieDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").doc(BOB_UID).get());
  await assertFails(
    charlieDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").where("senderUid", "==", ALICE_UID).get()
  );
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("claims").where("senderUid", "==", ALICE_UID).get()
  );

  // Charlie CAN overwrite stale chunk_0 from Alice's deleted drop
  await assertSucceeds(
    charlieDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(CHARLIE_UID, charlieCreatedAt, 0)
    )
  );
  await assertSucceeds(
    charlieDb.collection("cloud_drops").doc(VALID_KEY).update({ status: "READY", updatedAt: serverTs() })
  );

  // Bob's stale claim doc from Alice's drop MUST NOT grant chunk read access on Charlie's drop
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Bob trying to claim Charlie's drop WITHOUT overwriting the stale claim doc fails
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "CLAIMED",
      claimedByUid: BOB_UID,
      claimCount: 1,
      updatedAt: serverTs(),
    })
  );

  // Bob atomically claims Charlie's drop, overwriting the stale claim doc with Charlie's senderUid & dropCreatedAt
  await assertSucceeds(atomicClaim(bobDb, VALID_KEY, BOB_UID, CHARLIE_UID, charlieCreatedAt, "CLAIMED", 1));
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());
});

test("Red team guards: invalid dropKey, ghost fields, non-server timestamps, bad base64/salt/IV sizes, totalBytes bound, and cross-user tampering fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Bad drop key format
  await assertFails(aliceDb.collection("cloud_drops").doc("abc123").set(validDropPayload(ALICE_UID)));

  // Ghost field rejected
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID, { isAdmin: true }))
  );

  // totalBytes > totalChunks * 524288 rejected
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { totalChunks: 1, totalBytes: 600000 })
    )
  );

  // Client-supplied past or future timestamps rejected (must equal request.time / serverTimestamp())
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { createdAt: new Date(Date.now() - 2000) })
    )
  );
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) })
    )
  );

  // Invalid base64 or wrong length in cryptoSaltBase64 rejected (must be 22..24 chars)
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { cryptoSaltBase64: "not!valid@base64#salt" })
    )
  );
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { cryptoSaltBase64: "AAAAAAAAAAAAAAAA" })
    )
  );

  // Valid create, then Bob tries to delete or spoof chunk upload
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID)));
  const dropCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).delete());
  await assertFails(
    bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(BOB_UID, dropCreatedAt, 0)
    )
  );
});

test("Expiry guards: 10m+60s create bounds, expired get/claim/chunk-upload/READY blocked, sender cleanup allowed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Already-expired create rejected
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { expiresAtMillis: Date.now() - 1000 })
    )
  );

  // Expiry beyond 10m + 60s skew rejected
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, { expiresAtMillis: Date.now() + 720000 })
    )
  );

  // Seed an expired UPLOADING drop -> sender cannot upload chunk or transition to READY
  const expiredUploadKey = "120345";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("cloud_drops").doc(expiredUploadKey).set(
      validDropPayload(ALICE_UID, {
        status: "UPLOADING",
        expiresAtMillis: Date.now() - 1000,
      })
    );
  });
  const expiredUploadCreatedAt = await getCreatedAt(aliceDb, expiredUploadKey);
  await assertFails(
    aliceDb.collection("cloud_drops").doc(expiredUploadKey).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, expiredUploadCreatedAt, 0)
    )
  );
  await assertFails(
    aliceDb.collection("cloud_drops").doc(expiredUploadKey).update({
      status: "READY",
      updatedAt: serverTs(),
    })
  );
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(expiredUploadKey).update({
      status: "CANCELLED",
      updatedAt: serverTs(),
    })
  );
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(expiredUploadKey).delete());

  // Seed an expired READY drop directly via admin context
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("cloud_drops").doc(VALID_KEY).set(
      validDropPayload(ALICE_UID, {
        status: "READY",
        expiresAtMillis: Date.now() - 1000,
      })
    );
  });
  const expiredCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, expiredCreatedAt, 0)
    );
  });

  // Sender can still inspect expired drop & chunk
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Recipient cannot read expired drop/chunk or claim it
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).get());
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());
  await assertFails(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, expiredCreatedAt, "CLAIMED", 1));

  // Sender can still cancel and delete expired drop
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "CANCELLED",
      updatedAt: serverTs(),
    })
  );
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).delete());
});

test("State transitions and self-claim guards: CLAIMED -> READY, non-server updatedAt, and self-claim blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID)));
  const dropCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);

  // Client-supplied updatedAt blocked
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: new Date(Date.now() - 10000),
    })
  );

  // Mark READY
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: serverTs(),
    })
  );

  // Sender cannot self-claim
  await assertFails(atomicClaim(aliceDb, VALID_KEY, ALICE_UID, ALICE_UID, dropCreatedAt, "CLAIMED", 1));

  // Bob claims
  await assertSucceeds(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, dropCreatedAt, "CLAIMED", 1));

  // Sender cannot revert CLAIMED -> READY
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: serverTs(),
    })
  );

  // Sender CAN cancel a CLAIMED drop; once CANCELLED, non-sender cannot read drop or chunk
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "CANCELLED",
      updatedAt: serverTs(),
    })
  );
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).get());
});

test("Chunk guards: UPLOADING isolation, index/chunkId match, totalBytes/ratio bounds, ivBase64 length/chars, and post-READY upload block", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).set(validDropPayload(ALICE_UID, { totalChunks: 1, totalBytes: 1024 }))
  );
  const dropCreatedAt = await getCreatedAt(aliceDb, VALID_KEY);

  // Mismatched chunkId vs chunkIndex blocked
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_1").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0)
    )
  );

  // Out-of-bounds chunkIndex >= totalChunks blocked
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_1").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 1)
    )
  );

  // plainLength > parent.totalBytes blocked
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0, { plainLength: 2048 })
    )
  );

  // Oversized ciphertextBase64 relative to plainLength blocked
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0, {
        plainLength: 10,
        ciphertextBase64: "A".repeat(200),
      })
    )
  );

  // Invalid ivBase64 characters or wrong length (must be 16 chars) blocked
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0, { ivBase64: "bad*iv!chars#her" })
    )
  );
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0, { ivBase64: "MTIzNDU2Nzg5MDEyMzQ=" })
    )
  );

  // Valid chunk upload succeeds
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0)
    )
  );

  // Recipient cannot read chunk while parent is UPLOADING; sender can
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());
  await assertSucceeds(aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // Mark READY -> sender cannot upload new chunks; recipient still cannot read before claiming
  await assertSucceeds(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).update({
      status: "READY",
      updatedAt: serverTs(),
    })
  );
  await assertFails(
    aliceDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").set(
      validChunkPayload(ALICE_UID, dropCreatedAt, 0)
    )
  );
  await assertFails(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());

  // After atomic claim, recipient can read chunk while unexpired
  await assertSucceeds(atomicClaim(bobDb, VALID_KEY, BOB_UID, ALICE_UID, dropCreatedAt, "CLAIMED", 1));
  await assertSucceeds(bobDb.collection("cloud_drops").doc(VALID_KEY).collection("chunks").doc("chunk_0").get());
});
