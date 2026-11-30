const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_rebitto_123";
const BOB_UID = "bob_rebitto_456";
const ADMIN_UID = "admin_rebitto_001";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function validAccountPayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    userId: uid,
    email: "alice@example.com",
    phoneNumber: "+1 555 010 2030",
    phone: "+1 555 010 2030",
    displayName: "Alice",
    name: "Alice",
    marketingOptIn: false,
    authMethod: "GOOGLE_ACCOUNT",
    activeRbtModel: "RBT-Lite-1B",
    deviceRamGb: 6.0,
    fcmToken: "fcm_token_sample_12345",
    isOnline: true,
    totalChats: 0,
    lastActiveAt: past,
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

function validAdsConfigPayload(overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    adMode: "HYBRID_3_2",
    admobNativeUnitId: "ca-app-pub-3940256099942544/2247696110",
    customAds: [
      {
        id: "rebitto_pro_1",
        title: "Soren Ai Pro Models",
        subtitle: "Run RBT-2B 100% offline",
        ctaLabel: "Explore",
        targetUrl: "https://rebitto.in",
        active: true,
      },
    ],
    admobImpressions: 0,
    admobClicks: 0,
    customAdImpressions: 0,
    customAdClicks: 0,
    totalImpressions: 0,
    totalClicks: 0,
    customAdStats: {},
    updatedAt: past,
    ...overrides,
  };
}

test("Unauthenticated user & verified Admin Panel (abhishekkumarmahto379@gmail.com): app_config, blogs, and deletion_requests rules", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: "abhishekkumarmahto379@gmail.com",
      email_verified: true,
    })
    .firestore();

  await assertSucceeds(adminDb.collection("app_config").doc("ads").set(validAdsConfigPayload()));
  await assertSucceeds(
    adminDb.collection("app_config").doc("distribution").set({
      latestVersionCode: 4,
      latestVersionName: "2.2",
      apkDownloadUrl: "https://rebitto.in/soren-2.2.apk",
      forceUpdate: false,
      updatedAt: new Date(Date.now() - 2000),
    })
  );
  await assertSucceeds(
    adminDb.collection("blogs").doc("post_pub").set({
      title: "Introducing Soren AI",
      content: "100% on-device privacy.",
      published: true,
    })
  );
  await assertSucceeds(
    adminDb.collection("blogs").doc("post_draft").set({
      title: "Internal Draft",
      content: "Not ready yet.",
      published: false,
    })
  );

  // Unverified spoofed admin email must be rejected
  const spoofedAdminDb = testEnv
    .authenticatedContext("spoof_abhishek", {
      email: "abhishekkumarmahto379@gmail.com",
      email_verified: false,
    })
    .firestore();
  await assertFails(spoofedAdminDb.collection("blogs").doc("post_draft").get());
  await assertFails(
    spoofedAdminDb.collection("app_config").doc("distribution").update({ forceUpdate: true })
  );

  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Users PII remains strictly forbidden unauthenticated
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validAccountPayload(ALICE_UID))
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).delete());

  // app_config is publicly readable for website/app, but writes are blocked
  await assertSucceeds(unauthDb.collection("app_config").doc("ads").get());
  await assertSucceeds(unauthDb.collection("app_config").doc("distribution").get());
  await assertFails(unauthDb.collection("app_config").doc("distribution").update({ forceUpdate: true }));

  // blogs: published == true is publicly readable; drafts & unfiltered list are blocked
  await assertSucceeds(unauthDb.collection("blogs").doc("post_pub").get());
  await assertSucceeds(unauthDb.collection("blogs").where("published", "==", true).get());
  await assertFails(unauthDb.collection("blogs").doc("post_draft").get());
  await assertFails(unauthDb.collection("blogs").get());
  await assertFails(
    unauthDb.collection("blogs").doc("fake_post").set({ title: "Spam", published: true })
  );

  // deletion_requests: public create succeeds; reading/listing/updating/deleting is admin-only
  await assertSucceeds(
    unauthDb.collection("deletion_requests").doc("req_001").set({
      email: "user@example.com",
      reason: "Please delete my account",
      createdAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(unauthDb.collection("deletion_requests").doc("req_001").get());
  await assertFails(unauthDb.collection("deletion_requests").get());
  await assertFails(unauthDb.collection("deletion_requests").doc("req_001").delete());

  // Verified admin abhishekkumarmahto379@gmail.com can read, update deletion_requests and drafts
  await assertSucceeds(adminDb.collection("deletion_requests").get());
  await assertSucceeds(
    adminDb.collection("deletion_requests").doc("req_001").update({ status: "completed" })
  );
  await assertSucceeds(adminDb.collection("blogs").doc("post_draft").get());
});

test("Authenticated owner: valid Kotlin create, presence, offline telemetry sync, contact update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const docRef = aliceDb.collection("users").doc(ALICE_UID);

  await assertSucceeds(docRef.set(validAccountPayload(ALICE_UID)));
  await assertSucceeds(docRef.get());

  await assertSucceeds(
    docRef.update({
      marketingOptIn: true,
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  await assertSucceeds(
    docRef.update({
      phoneNumber: "+1 555 019 8844",
      phone: "+1 555 019 8844",
      displayName: "Alice R.",
      name: "Alice R.",
      updatedAt: new Date(Date.now() - 1500),
    })
  );

  await assertSucceeds(
    docRef.update({
      isOnline: false,
      lastActiveAt: new Date(Date.now() - 1200),
      updatedAt: new Date(Date.now() - 1200),
    })
  );

  await assertSucceeds(
    docRef.update({
      totalChats: 5,
      activeRbtModel: "RBT-2B-Edge",
      deviceRamGb: 8.0,
      fcmToken: "refreshed_fcm_token_999",
      lastActiveAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    docRef.update({
      totalChats: 2,
      lastActiveAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(docRef.delete());
});

test("Authenticated non-admin user: list on users collection is strictly forbidden; verified admin can list", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(ALICE_UID).set(validAccountPayload(ALICE_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").get());

  const spoofedAdminDb = testEnv
    .authenticatedContext("spoof_uid", {
      email: "cm2929694@gmail.com",
      email_verified: false,
    })
    .firestore();
  await assertFails(spoofedAdminDb.collection("users").get());

  const verifiedAdminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: "cm2929694@gmail.com",
      email_verified: true,
    })
    .firestore();
  await assertSucceeds(verifiedAdminDb.collection("users").get());
});

test("Cross-user isolation: Alice cannot read, overwrite, update, or delete Bob's account", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(BOB_UID)
      .set(validAccountPayload(BOB_UID, { email: "bob@example.com" }));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobRef = aliceDb.collection("users").doc(BOB_UID);

  await assertFails(bobRef.get());
  await assertFails(
    bobRef.update({
      isOnline: true,
      lastActiveAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(bobRef.delete());
});

test("app_config/ads: signed-in users can read & increment metrics via merge, but cannot tamper with adMode or customAds", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: "cm2929694@gmail.com",
      email_verified: true,
    })
    .firestore();

  const adsRefAdmin = adminDb.collection("app_config").doc("ads");
  await assertSucceeds(adsRefAdmin.set(validAdsConfigPayload()));

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adsRefAlice = aliceDb.collection("app_config").doc("ads");

  await assertSucceeds(adsRefAlice.get());

  await assertSucceeds(
    adsRefAlice.set(
      {
        admobImpressions: 3,
        admobClicks: 1,
        customAdImpressions: 2,
        customAdClicks: 1,
        totalImpressions: 5,
        totalClicks: 2,
        customAdStats: {
          rebitto_pro_1: { impressions: 2, clicks: 1 },
        },
        lastMetricSyncAt: new Date(Date.now() - 1000),
      },
      { merge: true }
    )
  );

  await assertFails(adsRefAlice.update({ adMode: "CUSTOM_ONLY" }));
  await assertFails(adsRefAlice.update({ customAds: [] }));
  await assertFails(adsRefAlice.delete());

  await assertFails(
    adsRefAlice.set(
      {
        admobImpressions: 1,
        lastMetricSyncAt: new Date(Date.now() - 500),
      },
      { merge: true }
    )
  );
});

test("Default deny catch-all: writing chats, prompts, or personal memories to Firestore is strictly forbidden", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("chats")
      .doc("chat_1")
      .set({ prompt: "Must never be stored in cloud" })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("memories")
      .doc("mem_1")
      .set({ fact: "Must never leave device" })
  );
  await assertFails(
    aliceDb.collection("chats").doc("chat_1").set({ userId: ALICE_UID, prompt: "Nope" })
  );
});
