"""
Batch Multi-Pose Generator for Dhilip likeness across quota windows.
Calibrated to user reference angles:
- FRONT VIEW: Floor-level 0-degree direct head-on camera shot looking into face/eyes.
- SIDE VIEW: Strict 90-degree lateral perpendicular profile showing complete body alignment.
"""

import os
import sys

REFERENCE_IMAGE = "/Users/dhiliprajendran/.gemini/antigravity/brain/ff546bc6-17fd-491b-a8b4-de8c4a9e4864/.user_uploaded/media_1791427147430_9f8420ce.jpg"
BRAIN_DIR = "/Users/dhiliprajendran/.gemini/antigravity/brain/ff546bc6-17fd-491b-a8b4-de8c4a9e4864"

BATCH_TASKS = [
    # --- BURST 1: FLOOR & PUSHUP TRUE FRONT (0-degree floor level) & TRUE SIDE (90-degree lateral) ---
    {
        "id": "dhilip_knee_pushup_front_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Camera placed directly at floor level on the mat, 0-degree straight head-on facing him directly in front. He is in the STARTING position of a knee push-up: arms straight and extended, hands planted on mat shoulder-width apart, looking directly into the camera lens with focused expression, chest upright, knees on the floor behind him. Wearing a black athletic performance t-shirt. Dark modern studio gym."
    },
    {
        "id": "dhilip_knee_pushup_front_bottom",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Camera placed directly at floor level on the mat, 0-degree straight head-on facing him directly in front. He is at the BOTTOM / PEAK CONTRACTION of a knee push-up: chest lowered close to the mat between his hands, elbows bent at 90 degrees pointing backwards, looking directly forward into the camera lens, knees resting on mat. Wearing a black athletic performance t-shirt. Dark modern studio gym."
    },
    {
        "id": "dhilip_knee_pushup_side_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Camera placed at a strict 90-degree lateral side profile perpendicular to his body. STARTING position of a knee push-up: hands on mat directly under shoulders, arms fully locked out, straight diagonal line from knees through hips to head, knees on mat with feet elevated slightly. Wearing a black athletic t-shirt and dark shorts. Dark studio gym."
    },
    {
        "id": "dhilip_knee_pushup_side_bottom",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Camera placed at a strict 90-degree lateral side profile perpendicular to his body. BOTTOM position of a knee push-up: chest lowered 2 inches from the mat, elbows bent at 90 degrees, perfectly flat straight spine from knees to head. Wearing a black athletic t-shirt and dark shorts. Dark studio gym."
    },
    {
        "id": "dhilip_pushup_front_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Floor-level camera placed directly on the floor head-on looking straight into his face and eyes at 0 degrees. He is in the STARTING top plank position of a standard push-up: arms straight, hands shoulder-width apart, looking forward toward the camera, toes on floor behind him. Wearing a black athletic performance t-shirt."
    },
    {
        "id": "dhilip_pushup_front_bottom",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Floor-level camera placed directly on the floor head-on looking straight into his face and eyes at 0 degrees. He is at the BOTTOM of a push-up: chest hovered 2 inches off the mat between hands, elbows flared at 45 degrees, looking directly into the camera lens, broad shoulders. Wearing a black athletic performance t-shirt."
    },
    {
        "id": "dhilip_cat_cow_front_cat",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Low camera placed on mat directly head-on facing him at 0 degrees. On all fours performing Cat Pose: hands under shoulders, head tucked down looking towards mat, spine arched upward. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_cat_cow_front_cow",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Low camera placed on mat directly head-on facing him at 0 degrees. On all fours performing Cow Pose: hands under shoulders, head lifted looking directly forward into camera, chest open, spine dipped. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_bird_dog_front",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Floor-level camera directly head-on facing him. On all fours, right arm extended straight forward toward the camera lens at eye level, left leg extended straight back, looking straight ahead. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_childs_pose_front",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Low floor-level camera directly in front facing him. Child's Pose: kneeling with hips on heels, chest folded forward, arms stretched long forward toward camera with palms down on mat. Wearing black athletic t-shirt."
    },
    {
        "id": "dhilip_plank_front",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Floor-level camera placed directly in front facing him at 0 degrees. Forearm Plank: forearms resting on mat, elbows under shoulders, looking straight ahead into camera, rigid core. Wearing black athletic t-shirt."
    },
    {
        "id": "dhilip_climber_front",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Floor-level camera directly head-on facing him at 0 degrees. Mountain Climber: high pushup plank, one knee driven forward towards chest, dynamic athletic position, looking forward. Wearing black athletic t-shirt."
    },

    # --- BURST 2: STANDING & BENCH TRUE SIDE POSES (Strict 90-degree lateral perpendicular profile) ---
    {
        "id": "dhilip_squat_side_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view showing full body from the side. STARTING position of squat: standing completely erect, upright spine, arms in front, feet flat on floor. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_squat_side_peak",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view showing full body from the side. PEAK / BOTTOM of squat: hips pushed back, thighs parallel to floor, upright torso, knees over mid-foot. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_curl_side_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view from the side. Standing holding black dumbbells at thighs with arms straight, upright posture. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_curl_side_peak",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view from the side. PEAK of dumbbell curl: elbows pinned to side ribcage, forearm curled up 90 degrees with contracted bicep. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_press_side_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view from the side. Standing holding dumbbells at shoulder level with elbows bent, upright vertical spine. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_press_side_peak",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view from the side. PEAK of overhead press: arms pressed vertically overhead locking out dumbbells directly above shoulders, straight vertical line. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_lateral_side_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view from the side. Standing holding dumbbells at sides, arms extended down. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_lateral_side_peak",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view from the side. PEAK of lateral raise: arms raised out parallel to floor at shoulder height. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_bench_side_start",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view looking at a flat workout bench. Lying flat on bench holding dumbbells at chest level, elbows bent at 90 degrees. Wearing black athletic t-shirt and dark shorts."
    },
    {
        "id": "dhilip_bench_side_peak",
        "aspect_ratio": "4:3",
        "prompt": "An ultra-realistic athletic gym photograph of the Indian man with short black hair and neat mustache from the reference image. Strict 90-degree lateral side profile view looking at a flat workout bench. Lying flat on bench, arms fully extended upward pressing dumbbells straight over chest. Wearing black athletic t-shirt and dark shorts."
    }
]

def check_status():
    print(f"=== DHILIP MULTI-POSE CALIBRATED MANIFEST ===")
    print(f"Total poses: {len(BATCH_TASKS)}")
    for t in BATCH_TASKS:
        matches = [f for f in os.listdir(BRAIN_DIR) if f.startswith(t['id'])]
        status = f"[DONE] {matches[0]}" if matches else "[PENDING]"
        print(f"  {status:30} {t['id']}")

if __name__ == "__main__":
    check_status()
