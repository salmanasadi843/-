const fs = require("node:fs");
const path = require("node:path");
const { after, before, beforeEach, test } = require("node:test");
const assert = require("node:assert/strict");
const {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} = require("@firebase/rules-unit-testing");

const projectId = "demo-darsyar-firestore-rules";
let env;

const teacherUid = "teacher-rules-test";
const classId = "class-a";
const lessonId = "lesson-a";

function classData(generationId = "generation-a") {
  return {
    ownerUid: teacherUid,
    classId,
    generationId,
    isPublished: true,
    title: "Rules test class",
  };
}

function lessonData(generationId = "generation-a", published = true) {
  return {
    ownerUid: teacherUid,
    lessonId,
    classId,
    generationId,
    isPublished: published,
    title: "Rules test lesson",
  };
}

async function seedTeacher() {
  await env.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc(`users/${teacherUid}`).set({ role: "TEACHER" });
    await db.doc(`approved_teachers/${teacherUid}`).set({
      ownerUid: teacherUid,
      enabled: true,
    });
  });
}

before(async () => {
  const rules = fs.readFileSync(path.join(__dirname, "..", "firestore.rules"), "utf8");
  env = await initializeTestEnvironment({
    projectId,
    firestore: { rules },
  });
});

beforeEach(async () => {
  await env.clearFirestore();
  await seedTeacher();
});

after(async () => {
  if (env) await env.cleanup();
});

test("approved teacher can create a generation-scoped class", async () => {
  const db = env.authenticatedContext(teacherUid).firestore();
  await assertSucceeds(
    db.doc(`published_classes/${teacherUid}__generation-a__${classId}`).set(classData())
  );
});

test("approved teacher can still create a legacy class document", async () => {
  const db = env.authenticatedContext(teacherUid).firestore();
  const { generationId, ...legacyData } = classData();
  await assertSucceeds(
    db.doc(`published_classes/${teacherUid}__${classId}`).set(legacyData)
  );
});

test("generation-scoped lesson can be published atomically with its matching class", async () => {
  const db = env.authenticatedContext(teacherUid).firestore();
  const batch = db.batch();
  batch.set(
    db.doc(`published_classes/${teacherUid}__generation-a__${classId}`),
    classData()
  );
  batch.set(
    db.doc(`published_lessons/${teacherUid}__generation-a__${lessonId}`),
    lessonData()
  );
  await assertSucceeds(batch.commit());
});

test("lesson cannot point to a class in a different generation", async () => {
  const db = env.authenticatedContext(teacherUid).firestore();
  const batch = db.batch();
  batch.set(
    db.doc(`published_classes/${teacherUid}__generation-a__${classId}`),
    classData("generation-a")
  );
  batch.set(
    db.doc(`published_lessons/${teacherUid}__generation-b__${lessonId}`),
    lessonData("generation-b")
  );
  await assertFails(batch.commit());
});

test("legacy lesson remains publishable with its legacy class", async () => {
  const db = env.authenticatedContext(teacherUid).firestore();
  const batch = db.batch();
  const { generationId: classGeneration, ...legacyClass } = classData();
  const { generationId: lessonGeneration, ...legacyLesson } = lessonData();
  batch.set(db.doc(`published_classes/${teacherUid}__${classId}`), legacyClass);
  batch.set(db.doc(`published_lessons/${teacherUid}__${lessonId}`), legacyLesson);
  await assertSucceeds(batch.commit());
});

test("unauthenticated user cannot create a published class", async () => {
  const db = env.unauthenticatedContext().firestore();
  await assertFails(
    db.doc(`published_classes/${teacherUid}__generation-a__${classId}`).set(classData())
  );
});

test("student can read a published lesson only when its class is in the same generation", async () => {
  await env.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc(`published_classes/${teacherUid}__generation-a__${classId}`).set(classData());
    await db.doc(`published_lessons/${teacherUid}__generation-a__${lessonId}`).set(lessonData());
  });
  const studentDb = env.authenticatedContext("student-rules-test").firestore();
  await assertSucceeds(
    studentDb.doc(`published_lessons/${teacherUid}__generation-a__${lessonId}`).get()
  );
});
