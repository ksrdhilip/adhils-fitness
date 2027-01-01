#!/usr/bin/env python3
"""
ADhils Fitness - Batch Exercise Demonstrations Generator with Dhilip's Likeness
Generates personalized front & side video assets for all remaining exercises
using Dhilip's uploaded reference image once model capacity resets.
"""

import os
import sys
import subprocess

PROJECT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REF_IMAGE = "/Users/dhiliprajendran/.gemini/antigravity/brain/ff546bc6-17fd-491b-a8b4-de8c4a9e4864/.user_uploaded/media_1791427147430_9f8420ce.jpg"
VIDEOS_DIR = os.path.join(PROJECT_DIR, "videos")
THUMBS_DIR = os.path.join(VIDEOS_DIR, "thumbs")
ASSETS_VIDEOS_DIR = os.path.join(PROJECT_DIR, "app/src/main/assets/videos")
ASSETS_THUMBS_DIR = os.path.join(ASSETS_VIDEOS_DIR, "thumbs")

# Remaining 45 exercises to be generated with Dhilip's likeness upon quota reset
REMAINING_EXERCISES = [
    {
        "id": "march",
        "name": "Easy marching",
        "start_desc": "standing upright in athletic gym attire, starting march with one knee lifted to hip height, arms pumping naturally",
        "peak_desc": "standing upright, opposite knee lifted high to hip level, opposite arm swinging forward in crisp athletic rhythm"
    },
    {
        "id": "calf-raise",
        "name": "Standing calf raise",
        "start_desc": "standing flat on feet shoulder-width apart, arms by sides, athletic upright posture",
        "peak_desc": "elevated high on tiptoes/balls of feet, calves fully contracted and peaked, maintaining perfect balance"
    },
    {
        "id": "arm-circles",
        "name": "Arm circles",
        "start_desc": "standing upright with arms extended straight out to sides at shoulder height, palms facing down",
        "peak_desc": "arms sweeping in controlled circular arc at shoulder height, chest proud, athletic posture"
    },
    {
        "id": "cat-cow",
        "name": "Cat-cow mobility",
        "start_desc": "on all fours on gym mat, wrists under shoulders, back arched upward like a cat with head dropped gently",
        "peak_desc": "on all fours on gym mat, belly relaxed downward, chest and tailbone lifted toward ceiling in cow stretch"
    },
    {
        "id": "childs-pose",
        "name": "Child's pose",
        "start_desc": "kneeling on mat, hips sitting back toward heels, chest sinking toward floor with arms reaching forward",
        "peak_desc": "deep child's pose, torso resting between thighs, arms stretched long forward on the mat, deep back stretch"
    },
    {
        "id": "dead-bug",
        "name": "Dead bug",
        "start_desc": "lying flat on back on gym mat, knees bent at 90 degrees above hips, arms extended straight toward ceiling",
        "peak_desc": "lying on back with core engaged, right arm extended back overhead and left leg straightened hovering just above the floor"
    },
    {
        "id": "bird-dog",
        "name": "Bird dog",
        "start_desc": "on all fours on mat, flat neutral spine, hands under shoulders, knees under hips",
        "peak_desc": "reaching right arm straight forward and left leg straight back parallel to the floor, holding steady balance"
    },
    {
        "id": "bridge",
        "name": "Glute bridge",
        "start_desc": "lying flat on back with knees bent and feet flat on gym mat hip-width apart, arms by sides",
        "peak_desc": "hips driven upward in a straight line from shoulders to knees, glutes fully squeezed at top"
    },
    {
        "id": "bench-dip",
        "name": "Bench dip",
        "start_desc": "hands gripping front edge of gym bench behind him, legs extended forward, arms straight supporting bodyweight",
        "peak_desc": "elbows bent at 90 degrees lowering hips just below bench level, triceps loaded, chest open"
    },
    {
        "id": "bench-press",
        "name": "Bench press",
        "start_desc": "lying flat on flat workout bench, dumbbells held at chest level with elbows at 45 degrees",
        "peak_desc": "pressing dumbbells straight up above chest with arms extended, pecs fully engaged"
    },
    {
        "id": "floor-press",
        "name": "Floor press",
        "start_desc": "lying flat on gym floor mat with knees bent, holding dumbbells at chest level with upper arms resting on floor",
        "peak_desc": "pressing dumbbells straight up toward ceiling, arms extended, chest fully contracted"
    },
    {
        "id": "incline-press",
        "name": "Incline press",
        "start_desc": "seated on incline bench at 45 degrees, holding dumbbells at upper chest level",
        "peak_desc": "pressing dumbbells upward and inward above upper chest, arms extended in strong athletic finish"
    },
    {
        "id": "band-chest-press",
        "name": "Band chest press",
        "start_desc": "standing staggered stance holding resistance band handles at chest level",
        "peak_desc": "pressing band handles straight forward to full arm extension, squeezing chest"
    },
    {
        "id": "band-pull-apart",
        "name": "Band pull-apart",
        "start_desc": "standing tall holding resistance band in front of chest at shoulder height with arms straight",
        "peak_desc": "pulling band wide horizontally until hands are spread wide and band touches chest, squeezing shoulder blades"
    },
    {
        "id": "band-face-pull",
        "name": "Band face pull",
        "start_desc": "standing upright holding anchored band in front with arms extended at eye level",
        "peak_desc": "pulling band elbows-high toward face and temples, external rotators and rear delts contracted"
    },
    {
        "id": "bent-over-row",
        "name": "Bent-over row",
        "start_desc": "hinged forward at hips at 45 degrees with flat back, holding dumbbells hanging down at arm length",
        "peak_desc": "rowing dumbbells up to ribs, elbows pulling back past torso, lats and upper back squeezed"
    },
    {
        "id": "chest-supported-row",
        "name": "Chest-supported row",
        "start_desc": "lying chest-down on incline bench, dumbbells hanging straight down below shoulders",
        "peak_desc": "rowing dumbbells upward along bench angle, retracting scapulae, upper back engaged"
    },
    {
        "id": "row",
        "name": "One-arm dumbbell row",
        "start_desc": "one hand on flat bench, flat back hinged at 45 degrees, other arm hanging down holding dumbbell",
        "peak_desc": "pulling dumbbell up toward hip crease, elbow driving high, lat contracted tightly"
    },
    {
        "id": "band-row",
        "name": "Band row",
        "start_desc": "standing hinged at hips holding anchored resistance band with arms extended forward",
        "peak_desc": "rowing band handles to sides of torso, elbows driving back, lats squeezed"
    },
    {
        "id": "rdl",
        "name": "Romanian deadlift",
        "start_desc": "standing tall holding dumbbells at thighs, shoulders back, slight knee bend",
        "peak_desc": "hinged back at hips with flat back, dumbbells lowered to mid-shin level, deep hamstring stretch"
    },
    {
        "id": "single-leg-rdl",
        "name": "Single-leg RDL",
        "start_desc": "standing tall on one foot, other foot hovering, dumbbell in hand",
        "peak_desc": "hinged forward on standing leg, non-working leg extended straight back in alignment with torso"
    },
    {
        "id": "band-rdl",
        "name": "Band RDL",
        "start_desc": "standing on resistance band holding handles at thighs, chest up",
        "peak_desc": "hinging hips back against band tension down to shin level, hamstrings loaded"
    },
    {
        "id": "good-morning",
        "name": "Good morning",
        "start_desc": "standing tall, hands behind head with elbows flared, slight knee bend",
        "peak_desc": "hinged forward at hips until torso is nearly parallel to floor with neutral spine, hamstrings stretched"
    },
    {
        "id": "reverse-lunge",
        "name": "Reverse lunge",
        "start_desc": "standing tall with feet together, hands at hips, ready to step back",
        "peak_desc": "stepped back into deep lunge, front knee at 90 degrees, back knee hovering 1 inch off floor"
    },
    {
        "id": "bulgarian-split-squat",
        "name": "Bulgarian split squat",
        "start_desc": "rear foot elevated on bench behind him, front foot planted forward, standing upright",
        "peak_desc": "descended into deep single-leg squat, front thigh parallel to ground, upright posture"
    },
    {
        "id": "dumbbell-split-squat",
        "name": "Dumbbell split squat",
        "start_desc": "standing in stationary split stance holding dumbbells by sides, tall chest",
        "peak_desc": "lowered into deep split squat, both knees bent at 90 degrees, core braced"
    },
    {
        "id": "step-up",
        "name": "Dumbbell step-up",
        "start_desc": "standing facing plyo box/bench, one foot planted firmly on top of the box",
        "peak_desc": "driven up onto box to full hip and knee extension, opposite knee driving high"
    },
    {
        "id": "hip-thrust",
        "name": "Hip thrust",
        "start_desc": "upper back rested across gym bench, hips low toward floor, knees bent with feet flat",
        "peak_desc": "hips driven up into full lockout, torso and thighs forming horizontal tabletop, glutes clenched"
    },
    {
        "id": "single-leg-bridge",
        "name": "Single-leg glute bridge",
        "start_desc": "lying on back on mat, one foot planted, other leg lifted straight up in the air",
        "peak_desc": "hips driven high on working leg, glute squeezed at top, straight diagonal line"
    },
    {
        "id": "dumbbell-swing",
        "name": "Dumbbell swing",
        "start_desc": "hinged at hips with knees bent, dumbbell swinging back between legs",
        "peak_desc": "explosive hip snap standing tall, dumbbell floating up to chest/eye level, core locked"
    },
    {
        "id": "mountain-climber",
        "name": "Mountain climber",
        "start_desc": "high plank position with arms straight, hands under shoulders, core tight",
        "peak_desc": "driving one knee forward aggressively toward chest while maintaining flat back"
    },
    {
        "id": "inchworm",
        "name": "Inchworm",
        "start_desc": "standing tall, bending forward with fingertips touching floor near feet",
        "peak_desc": "hands walked all the way out into full extended high plank position, body rigid"
    },
    {
        "id": "russian-twist",
        "name": "Russian twist",
        "start_desc": "seated in V-sit position on mat with feet elevated, holding hands/weight centered at chest",
        "peak_desc": "torso rotated fully to the right, tapping weight near hip, obliques engaged"
    },
    {
        "id": "shrug",
        "name": "Dumbbell shrug",
        "start_desc": "standing tall holding heavy dumbbells at sides, arms relaxed and straight",
        "peak_desc": "shoulders elevated forcefully toward ears, traps fully contracted, paused at peak"
    },
    {
        "id": "tricep-extension",
        "name": "Overhead tricep extension",
        "start_desc": "standing upright holding dumbbell overhead with both hands, elbows pointing forward",
        "peak_desc": "lowering dumbbell behind head by bending elbows to 90 degrees, deep tricep stretch"
    },
    {
        "id": "tricep-kickback",
        "name": "Tricep kickback",
        "start_desc": "hinged forward at 45 degrees, upper arm pinned parallel to torso, elbow bent 90 degrees",
        "peak_desc": "forearm extended straight back until entire arm is locked straight, tricep peaked"
    },
    {
        "id": "band-pushdown",
        "name": "Band tricep pushdown",
        "start_desc": "standing upright, elbows tucked at sides, holding high-anchored band at chest height",
        "peak_desc": "pushing band handles down until arms are locked out straight, triceps squeezed"
    },
    {
        "id": "reverse-fly",
        "name": "Reverse fly",
        "start_desc": "hinged at hips with flat back, holding dumbbells hanging down with elbows slightly bent",
        "peak_desc": "raising dumbbells out wide to sides until arms are level with shoulders, rear delts squeezed"
    },
    {
        "id": "pallof-press",
        "name": "Pallof press",
        "start_desc": "standing athletic stance sideways to anchor, holding band at center of chest with both hands",
        "peak_desc": "pressing band straight out in front of chest resisting rotational pull, anti-rotation core lock"
    },
    {
        "id": "suitcase-hold",
        "name": "Suitcase carry / hold",
        "start_desc": "standing tall holding a heavy dumbbell in right hand only, left side free, posture upright",
        "peak_desc": "marching / standing with shoulders level, resisting lateral flexion, obliques firing hard"
    },
    {
        "id": "superman-pull",
        "name": "Superman pull",
        "start_desc": "lying face-down on gym mat, arms reaching forward, toes pointed",
        "peak_desc": "chest and thighs lifted off floor, elbows pulling back toward ribs, lower back and lats firing"
    },
    {
        "id": "thoracic-rotation",
        "name": "Thoracic rotation",
        "start_desc": "on all fours on mat, one hand placed lightly behind head, elbow pointing down",
        "peak_desc": "rotating upper spine to point elbow up toward ceiling, opening chest"
    },
    {
        "id": "hip-openers",
        "name": "Standing hip opener",
        "start_desc": "standing tall, lifting one knee up in front to hip level",
        "peak_desc": "rotating knee outward in a smooth circle to open the hip, maintaining steady balance"
    },
    {
        "id": "worlds-greatest-stretch",
        "name": "World's greatest stretch",
        "start_desc": "deep lunge on floor with both hands inside front foot, back leg straight",
        "peak_desc": "rotating torso toward front knee and reaching inside arm straight up to ceiling, chest open"
    },
    {
        "id": "weighted-calf-raise",
        "name": "Weighted calf raise",
        "start_desc": "standing tall holding dumbbells at sides, feet parallel, chest high",
        "peak_desc": "pressing up onto balls of feet, calves fully peaked, controlled hold at top"
    }
]

def make_video_loop(front_frames, side_frames, ex_id):
    """Combines front and side frames into synchronized dual 720x480 MP4 loop."""
    f0, f1 = front_frames
    s0, s1 = side_frames
    
    out_dual = os.path.join(VIDEOS_DIR, f"{ex_id}.mp4")
    out_front = os.path.join(VIDEOS_DIR, f"{ex_id}_front.mp4")
    out_side = os.path.join(VIDEOS_DIR, f"{ex_id}_side.mp4")
    
    # 1. Front MP4 loop
    subprocess.run([
        "ffmpeg", "-y",
        "-loop", "1", "-t", "1.4", "-i", f0,
        "-loop", "1", "-t", "1.4", "-i", f1,
        "-loop", "1", "-t", "1.4", "-i", f0,
        "-filter_complex",
        "[0:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[v0]; "
        "[1:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[v1]; "
        "[2:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[v2]; "
        "[v0][v1]xfade=transition=fade:duration=0.5:offset=0.9[x0]; "
        "[x0][v2]xfade=transition=fade:duration=0.5:offset=1.8[outv]",
        "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
        out_front
    ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    
    # 2. Side MP4 loop
    subprocess.run([
        "ffmpeg", "-y",
        "-loop", "1", "-t", "1.4", "-i", s0,
        "-loop", "1", "-t", "1.4", "-i", s1,
        "-loop", "1", "-t", "1.4", "-i", s0,
        "-filter_complex",
        "[0:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[v0]; "
        "[1:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[v1]; "
        "[2:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[v2]; "
        "[v0][v1]xfade=transition=fade:duration=0.5:offset=0.9[x0]; "
        "[x0][v2]xfade=transition=fade:duration=0.5:offset=1.8[outv]",
        "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
        out_side
    ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    
    # 3. Synchronized Dual MP4 (Left 360 + Right 360 = 720x480)
    subprocess.run([
        "ffmpeg", "-y",
        "-i", out_front,
        "-i", out_side,
        "-filter_complex",
        "[0:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1[left]; "
        "[1:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1[right]; "
        "[left][right]hstack=inputs=2[outv]",
        "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
        out_dual
    ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    
    # Keyframe thumbs
    subprocess.run(["ffmpeg", "-y", "-i", out_dual, "-ss", "00:00:00.3", "-vframes", "1", os.path.join(THUMBS_DIR, f"{ex_id}_0.jpg")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    subprocess.run(["ffmpeg", "-y", "-i", out_dual, "-ss", "00:00:01.3", "-vframes", "1", os.path.join(THUMBS_DIR, f"{ex_id}_1.jpg")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    subprocess.run(["ffmpeg", "-y", "-i", out_front, "-ss", "00:00:00.3", "-vframes", "1", os.path.join(THUMBS_DIR, f"{ex_id}_front_0.jpg")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    subprocess.run(["ffmpeg", "-y", "-i", out_front, "-ss", "00:00:01.3", "-vframes", "1", os.path.join(THUMBS_DIR, f"{ex_id}_front_1.jpg")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    subprocess.run(["ffmpeg", "-y", "-i", out_side, "-ss", "00:00:00.3", "-vframes", "1", os.path.join(THUMBS_DIR, f"{ex_id}_side_0.jpg")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    subprocess.run(["ffmpeg", "-y", "-i", out_side, "-ss", "00:00:01.3", "-vframes", "1", os.path.join(THUMBS_DIR, f"{ex_id}_side_1.jpg")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)

    # Sync to Android assets
    subprocess.run(["cp", out_dual, os.path.join(ASSETS_VIDEOS_DIR, f"{ex_id}.mp4")], check=True)
    subprocess.run(["cp", out_front, os.path.join(ASSETS_VIDEOS_DIR, f"{ex_id}_front.mp4")], check=True)
    subprocess.run(["cp", out_side, os.path.join(ASSETS_VIDEOS_DIR, f"{ex_id}_side.mp4")], check=True)
    for s in [f"{ex_id}_0.jpg", f"{ex_id}_1.jpg", f"{ex_id}_front_0.jpg", f"{ex_id}_front_1.jpg", f"{ex_id}_side_0.jpg", f"{ex_id}_side_1.jpg"]:
        subprocess.run(["cp", os.path.join(THUMBS_DIR, s), os.path.join(ASSETS_THUMBS_DIR, s)], check=True)

if __name__ == "__main__":
    print(f"Catalog generator ready for {len(REMAINING_EXERCISES)} exercises.")
