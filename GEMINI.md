# ADhils Fitness Constitution & Engineering Rules

## 1. Absolute Rule on Exercise Demonstrations & Likeness
1. **Authentic Exercise Fidelity**:
   - Every exercise tutorial/demonstration video and thumbnail must accurately depict the **exact, specific workout movement** designated for that exercise (e.g., a Bicep Curl must be an actual bicep curl; a Bench Press must be an actual horizontal chest press on a bench).
   - **Never** substitute, remap, or borrow movements from different or unrelated exercises (e.g., do not substitute overhead press for bench press, or RDL for squats).

2. **AI-Generated Visuals with Given Face**:
   - All exercise visuals (front 0° view, side 90° view, dual view) must use the AI-generated demonstration videos/frames featuring the designated user's face and likeness.
   - Never use random exercises or third-party body doubles that distort the user's likeness or misrepresent the exercise.

3. **No Unapproved Reinventions or Substitutions**:
   - **Do not invent new workarounds, shortcuts, or remappings** without explicit user permission.
   - If an asset is missing, ambiguous, or constrained by API quotas:
     - **STOP immediately**.
     - Ask the user directly with the proposed plan and technical alternatives.
     - **Proceed only if and when the user explicitly approves the plan.**

4. **Consistent Gym Background & Workout Attire**:
   - The gym background environment (dark aesthetic gym setting) and workout attire/dress must remain strictly uniform and consistent across all exercise tutorials, motion players, thumbnails, and body type / physique archetype definitions throughout the entire application.
   - Never use mismatched backgrounds or contrasting clothing styles that disrupt visual unity.

---

## 2. Architecture & Codebase Guidelines
1. **Multiplatform Parity**:
   - Features, models, and business logic implemented in `shared/` must maintain 100% parity across Android (`app/`) and iOS (`iosApp/`).
2. **Offline-First & Security**:
   - Personal user data (selfies, face embeddings, check-in photos) must be encrypted and stored securely.
   - Local AI and video processing must never leak sensitive biometric data to unauthenticated endpoints.
