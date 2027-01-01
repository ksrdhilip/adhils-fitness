import os
import sys
import urllib.request
import subprocess
from concurrent.futures import ThreadPoolExecutor

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PROJECT_DIR = os.path.dirname(SCRIPT_DIR)
VIDEOS_DIR = os.path.join(PROJECT_DIR, "videos")
THUMBS_DIR = os.path.join(VIDEOS_DIR, "thumbs")
CACHE_DIR = os.path.join(PROJECT_DIR, ".cache_exercises")
ASSETS_VIDEOS_DIR = os.path.join(PROJECT_DIR, "app/src/main/assets/videos")
ASSETS_THUMBS_DIR = os.path.join(ASSETS_VIDEOS_DIR, "thumbs")

os.makedirs(VIDEOS_DIR, exist_ok=True)
os.makedirs(THUMBS_DIR, exist_ok=True)
os.makedirs(CACHE_DIR, exist_ok=True)
os.makedirs(ASSETS_VIDEOS_DIR, exist_ok=True)
os.makedirs(ASSETS_THUMBS_DIR, exist_ok=True)

BRAIN_DIR = '/Users/dhiliprajendran/.gemini/antigravity/brain/ff546bc6-17fd-491b-a8b4-de8c4a9e4864'

DHILIP_ASSETS = {
    # Pushups
    'pushup_front': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_start_1791499312995.jpg',
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_bottom_1791499325870.jpg'
    ],
    'pushup_side': [
        f'{BRAIN_DIR}/dhilip_pushup_start_1791427354866.jpg',
        f'{BRAIN_DIR}/dhilip_pushup_bottom_1791427384725.jpg'
    ],
    'knee-pushup_front': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_start_1791499312995.jpg',
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_bottom_1791499325870.jpg'
    ],
    'knee-pushup_side': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_side_start_1791499340190.jpg',
        f'{BRAIN_DIR}/dhilip_knee_pushup_side_bottom_1791499352100.jpg'
    ],

    # Planks & Core Holds (Active high to low / supine core)
    'plank_front': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_start_1791499312995.jpg',
        f'{BRAIN_DIR}/dhilip_plank_front_1791499457377.jpg'
    ],
    'plank_side': [
        f'{BRAIN_DIR}/dhilip_pushup_start_1791427354866.jpg',
        f'{BRAIN_DIR}/dhilip_plank_1791427733224.jpg'
    ],
    'side-plank_front': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_start_1791499312995.jpg',
        f'{BRAIN_DIR}/dhilip_plank_front_1791499457377.jpg'
    ],
    'side-plank_side': [
        f'{BRAIN_DIR}/dhilip_plank_1791427733224.jpg',
        f'{BRAIN_DIR}/dhilip_pushup_start_1791427354866.jpg'
    ],
    'hollow-hold_front': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_russian_twist_peak_1791481769645.jpg'
    ],
    'hollow-hold_side': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_dead_bug_peak_1791481695491.jpg'
    ],

    # Child's pose (Active tabletop to fold)
    'childs-pose_front': [
        f'{BRAIN_DIR}/dhilip_cat_cow_front_cow_1791499424011.jpg',
        f'{BRAIN_DIR}/dhilip_childs_pose_front_1791499471653.jpg'
    ],
    'childs-pose_side': [
        f'{BRAIN_DIR}/dhilip_cat_pose_1791481496989.jpg',
        f'{BRAIN_DIR}/dhilip_child_pose_1791481596114.jpg'
    ],

    # Cat-Cow
    'cat-cow_front': [
        f'{BRAIN_DIR}/dhilip_cat_cow_front_cat_1791499379968.jpg',
        f'{BRAIN_DIR}/dhilip_cat_cow_front_cow_1791499424011.jpg'
    ],
    'cat-cow_side': [
        f'{BRAIN_DIR}/dhilip_cat_pose_1791481496989.jpg',
        f'{BRAIN_DIR}/dhilip_cow_pose_1791481526069.jpg'
    ],

    # Bird Dog & Thoracic Rotation
    'bird-dog_front': [
        f'{BRAIN_DIR}/dhilip_cat_cow_front_cow_1791499424011.jpg',
        f'{BRAIN_DIR}/dhilip_cat_cow_front_cat_1791499379968.jpg'
    ],
    'bird-dog_side': [
        f'{BRAIN_DIR}/dhilip_cat_pose_1791481496989.jpg',
        f'{BRAIN_DIR}/dhilip_bird_dog_1791481659128.jpg'
    ],

    # Mountain Climber & Inchworm
    'mountain-climber_front': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_start_1791499312995.jpg',
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_bottom_1791499325870.jpg'
    ],
    'mountain-climber_side': [
        f'{BRAIN_DIR}/dhilip_pushup_start_1791427354866.jpg',
        f'{BRAIN_DIR}/dhilip_climber_peak_1791481788485.jpg'
    ],
    'inchworm_front': [
        f'{BRAIN_DIR}/dhilip_rdl_peak_1791463377854.jpg',
        f'{BRAIN_DIR}/dhilip_knee_pushup_front_start_1791499312995.jpg'
    ],
    'inchworm_side': [
        f'{BRAIN_DIR}/dhilip_rdl_side_peak_1791463432145.jpg',
        f'{BRAIN_DIR}/dhilip_pushup_start_1791427354866.jpg'
    ],

    # Squat Variations
    'bodyweight-squat_front': [
        f'{BRAIN_DIR}/dhilip_squat_start_1791427227129.jpg',
        f'{BRAIN_DIR}/dhilip_squat_peak_1791427246796.jpg'
    ],
    'bodyweight-squat_side': [
        f'{BRAIN_DIR}/dhilip_squat_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_squat_side_peak.jpg'
    ],
    'goblet-squat_front': [
        f'{BRAIN_DIR}/dhilip_goblet_start_1791427844959.jpg',
        f'{BRAIN_DIR}/dhilip_squat_peak_1791427246796.jpg'
    ],
    'goblet-squat_side': [
        f'{BRAIN_DIR}/dhilip_squat_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_squat_side_peak.jpg'
    ],
    'sumo-squat_front': [
        f'{BRAIN_DIR}/dhilip_sumo_squat_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_sumo_squat_front_peak.jpg'
    ],
    'sumo-squat_side': [
        f'{BRAIN_DIR}/dhilip_squat_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_squat_side_peak.jpg'
    ],

    # Curls
    'curl_front': [
        f'{BRAIN_DIR}/dhilip_curl_start_1791427599858.jpg',
        f'{BRAIN_DIR}/dhilip_curl_peak_1791427621404.jpg'
    ],
    'curl_side': [
        f'{BRAIN_DIR}/dhilip_incline_curl_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_incline_curl_side_peak.jpg'
    ],
    'hammer-curl_front': [
        f'{BRAIN_DIR}/dhilip_hammer_curl_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_hammer_curl_front_peak.jpg'
    ],
    'hammer-curl_side': [
        f'{BRAIN_DIR}/dhilip_incline_curl_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_incline_curl_side_peak.jpg'
    ],
    'incline-curl_front': [
        f'{BRAIN_DIR}/dhilip_curl_start_1791427599858.jpg',
        f'{BRAIN_DIR}/dhilip_curl_peak_1791427621404.jpg'
    ],
    'incline-curl_side': [
        f'{BRAIN_DIR}/dhilip_incline_curl_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_incline_curl_side_peak.jpg'
    ],

    # Standing Overhead Press & Core
    'press_front': [
        f'{BRAIN_DIR}/dhilip_press_start_1791427671385.jpg',
        f'{BRAIN_DIR}/dhilip_press_peak_1791427696884.jpg'
    ],
    'press_side': [
        f'{BRAIN_DIR}/dhilip_tricep_side_start_1791481454199.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_side_peak_1791481475701.jpg'
    ],
    'pallof-press_front': [
        f'{BRAIN_DIR}/dhilip_pallof_press_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_pallof_press_front_peak.jpg'
    ],
    'pallof-press_side': [
        f'{BRAIN_DIR}/dhilip_tricep_side_start_1791481454199.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_side_peak_1791481475701.jpg'
    ],

    # Bench & Floor Presses (Chest level push)
    'bench-press_front': [
        f'{BRAIN_DIR}/dhilip_floor_press_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_floor_press_front_peak.jpg'
    ],
    'bench-press_side': [
        f'{BRAIN_DIR}/dhilip_bench_press_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_bench_press_side_peak.jpg'
    ],
    'floor-press_front': [
        f'{BRAIN_DIR}/dhilip_floor_press_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_floor_press_front_peak.jpg'
    ],
    'floor-press_side': [
        f'{BRAIN_DIR}/dhilip_bench_press_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_bench_press_side_peak.jpg'
    ],
    'incline-press_front': [
        f'{BRAIN_DIR}/dhilip_incline_press_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_incline_press_front_peak.jpg'
    ],
    'incline-press_side': [
        f'{BRAIN_DIR}/dhilip_bench_press_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_bench_press_side_peak.jpg'
    ],

    # Lateral & Front Raises
    'lateral-raise_front': [
        f'{BRAIN_DIR}/dhilip_lateral_start_1791427770534.jpg',
        f'{BRAIN_DIR}/dhilip_lateral_peak_1791427797426.jpg'
    ],
    'lateral-raise_side': [
        f'{BRAIN_DIR}/dhilip_rdl_side_start_1791463407985.jpg',
        f'{BRAIN_DIR}/dhilip_arm_circles_side_peak_1791446443523.jpg'
    ],
    'front-raise_front': [
        f'{BRAIN_DIR}/dhilip_front_raise_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_front_raise_front_peak.jpg'
    ],
    'front-raise_side': [
        f'{BRAIN_DIR}/dhilip_rdl_side_start_1791463407985.jpg',
        f'{BRAIN_DIR}/dhilip_arm_circles_side_peak_1791446443523.jpg'
    ],

    # Bridge & Hip Thrust
    'bridge_front': [
        f'{BRAIN_DIR}/dhilip_bridge_start_1791463890013.jpg',
        f'{BRAIN_DIR}/dhilip_bridge_high_peak_1791463959655.jpg'
    ],
    'bridge_side': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_bridge_high_peak_1791463959655.jpg'
    ],
    'hip-thrust_front': [
        f'{BRAIN_DIR}/dhilip_hip_thrust_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_hip_thrust_front_peak.jpg'
    ],
    'hip-thrust_side': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_bridge_high_peak_1791463959655.jpg'
    ],
    'single-leg-bridge_front': [
        f'{BRAIN_DIR}/dhilip_single_leg_bridge_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_single_leg_bridge_front_peak.jpg'
    ],
    'single-leg-bridge_side': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_bridge_high_peak_1791463959655.jpg'
    ],

    # Supine Core
    'dead-bug_front': [
        f'{BRAIN_DIR}/dhilip_dead_bug_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_dead_bug_front_peak.jpg'
    ],
    'dead-bug_side': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_dead_bug_peak_1791481695491.jpg'
    ],
    'russian-twist_front': [
        f'{BRAIN_DIR}/dhilip_russian_twist_front_start.jpg',
        f'{BRAIN_DIR}/dhilip_russian_twist_front_peak.jpg'
    ],
    'russian-twist_side': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_russian_twist_peak_1791481769645.jpg'
    ],
    'superman_front': [
        f'{BRAIN_DIR}/dhilip_bridge_flat_1791463911956.jpg',
        f'{BRAIN_DIR}/dhilip_superman_peak_1791481721610.jpg'
    ],
    'superman_side': [
        f'{BRAIN_DIR}/dhilip_knee_pushup_side_bottom_1791499352100.jpg',
        f'{BRAIN_DIR}/dhilip_superman_peak_1791481721610.jpg'
    ],

    # Triceps
    'tricep_front': [
        f'{BRAIN_DIR}/dhilip_tricep_start_1791481376368.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_peak_1791481428941.jpg'
    ],
    'tricep_side': [
        f'{BRAIN_DIR}/dhilip_tricep_side_start_1791481454199.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_side_peak_1791481475701.jpg'
    ],
    'tricep-kickback_front': [
        f'{BRAIN_DIR}/dhilip_tricep_start_1791481376368.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_peak_1791481428941.jpg'
    ],
    'tricep-kickback_side': [
        f'{BRAIN_DIR}/dhilip_tricep_kickback_side_start.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_kickback_side_peak.jpg'
    ],
    'bench-dip_front': [
        f'{BRAIN_DIR}/dhilip_tricep_start_1791481376368.jpg',
        f'{BRAIN_DIR}/dhilip_tricep_peak_1791481428941.jpg'
    ],
    'bench-dip_side': [
        f'{BRAIN_DIR}/dhilip_tricep_side_start_1791481454199.jpg',
        f'{BRAIN_DIR}/dhilip_bench_dip_1791481815136.jpg'
    ],

    # Standing Lower & Cardio
    'arm-circles_front': [
        f'{BRAIN_DIR}/dhilip_arm_circles_start_1791446323903.jpg',
        f'{BRAIN_DIR}/dhilip_arm_circles_peak_1791446344895.jpg'
    ],
    'arm-circles_side': [
        f'{BRAIN_DIR}/dhilip_arm_circles_side_start_1791446381128.jpg',
        f'{BRAIN_DIR}/dhilip_arm_circles_side_peak_1791446443523.jpg'
    ],
    'calf-raise_front': [
        f'{BRAIN_DIR}/dhilip_calf_start_1791446174462.jpg',
        f'{BRAIN_DIR}/dhilip_calf_peak_1791446242486.jpg'
    ],
    'calf-raise_side': [
        f'{BRAIN_DIR}/dhilip_calf_side_start_1791446263256.jpg',
        f'{BRAIN_DIR}/dhilip_calf_side_peak_1791446282305.jpg'
    ],
    'march_front': [
        f'{BRAIN_DIR}/dhilip_march_start_1791445742430.jpg',
        f'{BRAIN_DIR}/dhilip_march_peak_1791445896474.jpg'
    ],
    'march_side': [
        f'{BRAIN_DIR}/dhilip_march_side_start_1791445932990.jpg',
        f'{BRAIN_DIR}/dhilip_march_side_peak_1791445970784.jpg'
    ],
    'rdl_front': [
        f'{BRAIN_DIR}/dhilip_rdl_start_1791463323889.jpg',
        f'{BRAIN_DIR}/dhilip_rdl_peak_1791463377854.jpg'
    ],
    'rdl_side': [
        f'{BRAIN_DIR}/dhilip_rdl_side_start_1791463407985.jpg',
        f'{BRAIN_DIR}/dhilip_rdl_side_peak_1791463432145.jpg'
    ],
    'row_front': [
        f'{BRAIN_DIR}/dhilip_row_start_1791463571949.jpg',
        f'{BRAIN_DIR}/dhilip_row_peak_1791463596785.jpg'
    ],
    'row_side': [
        f'{BRAIN_DIR}/dhilip_row_side_start_1791463614695.jpg',
        f'{BRAIN_DIR}/dhilip_row_side_peak_1791463681474.jpg'
    ],
    'lunge_front': [
        f'{BRAIN_DIR}/dhilip_rdl_start_1791463323889.jpg',
        f'{BRAIN_DIR}/dhilip_lunge_peak_1791463748115.jpg'
    ],
    'lunge_side': [
        f'{BRAIN_DIR}/dhilip_rdl_side_start_1791463407985.jpg',
        f'{BRAIN_DIR}/dhilip_lunge_side_peak_1791463871477.jpg'
    ]
}

# Complete Front and Side mapping for all 68 exercises
EXERCISE_DUAL_MAP = {
    'arm-circles': ('DHILIP_arm-circles_front', 'DHILIP_arm-circles_side'),
    'arnold-press': ('DHILIP_press_front', 'DHILIP_press_side'),
    'band-chest-press': ('DHILIP_bench-press_front', 'DHILIP_bench-press_side'),
    'band-curl': ('DHILIP_curl_front', 'DHILIP_curl_side'),
    'band-face-pull': ('DHILIP_arm-circles_front', 'DHILIP_arm-circles_side'),
    'band-lateral-raise': ('DHILIP_lateral-raise_front', 'DHILIP_lateral-raise_side'),
    'band-press': ('DHILIP_press_front', 'DHILIP_press_side'),
    'band-pull-apart': ('DHILIP_arm-circles_front', 'DHILIP_arm-circles_side'),
    'band-pushdown': ('DHILIP_tricep_front', 'DHILIP_tricep_side'),
    'band-rdl': ('DHILIP_rdl_front', 'DHILIP_rdl_side'),
    'band-row': ('DHILIP_row_front', 'DHILIP_row_side'),
    'band-squat': ('DHILIP_bodyweight-squat_front', 'DHILIP_bodyweight-squat_side'),
    'bench-dip': ('DHILIP_bench-dip_front', 'DHILIP_bench-dip_side'),
    'bench-press': ('DHILIP_bench-press_front', 'DHILIP_bench-press_side'),
    'bent-over-row': ('DHILIP_row_front', 'DHILIP_row_side'),
    'bird-dog': ('DHILIP_bird-dog_front', 'DHILIP_bird-dog_side'),
    'bodyweight-squat': ('DHILIP_bodyweight-squat_front', 'DHILIP_bodyweight-squat_side'),
    'bridge': ('DHILIP_bridge_front', 'DHILIP_bridge_side'),
    'bulgarian-split-squat': ('DHILIP_lunge_front', 'DHILIP_lunge_side'),
    'calf-raise': ('DHILIP_calf-raise_front', 'DHILIP_calf-raise_side'),
    'cat-cow': ('DHILIP_cat-cow_front', 'DHILIP_cat-cow_side'),
    'chest-supported-row': ('DHILIP_row_front', 'DHILIP_row_side'),
    'childs-pose': ('DHILIP_childs-pose_front', 'DHILIP_childs-pose_side'),
    'curl': ('DHILIP_curl_front', 'DHILIP_curl_side'),
    'dead-bug': ('DHILIP_dead-bug_front', 'DHILIP_dead-bug_side'),
    'dumbbell-split-squat': ('DHILIP_lunge_front', 'DHILIP_lunge_side'),
    'dumbbell-swing': ('DHILIP_rdl_front', 'DHILIP_rdl_side'),
    'floor-press': ('DHILIP_floor-press_front', 'DHILIP_floor-press_side'),
    'front-raise': ('DHILIP_front-raise_front', 'DHILIP_front-raise_side'),
    'goblet-squat': ('DHILIP_goblet-squat_front', 'DHILIP_goblet-squat_side'),
    'good-morning': ('DHILIP_rdl_front', 'DHILIP_rdl_side'),
    'hammer-curl': ('DHILIP_hammer-curl_front', 'DHILIP_hammer-curl_side'),
    'hip-openers': ('DHILIP_march_front', 'DHILIP_march_side'),
    'hip-thrust': ('DHILIP_hip-thrust_front', 'DHILIP_hip-thrust_side'),
    'hollow-hold': ('DHILIP_hollow-hold_front', 'DHILIP_hollow-hold_side'),
    'inchworm': ('DHILIP_inchworm_front', 'DHILIP_inchworm_side'),
    'incline-curl': ('DHILIP_incline-curl_front', 'DHILIP_incline-curl_side'),
    'incline-press': ('DHILIP_incline-press_front', 'DHILIP_incline-press_side'),
    'incline-pushup': ('DHILIP_pushup_front', 'DHILIP_pushup_side'),
    'knee-pushup': ('DHILIP_knee-pushup_front', 'DHILIP_knee-pushup_side'),
    'lateral-raise': ('DHILIP_lateral-raise_front', 'DHILIP_lateral-raise_side'),
    'march': ('DHILIP_march_front', 'DHILIP_march_side'),
    'mountain-climber': ('DHILIP_mountain-climber_front', 'DHILIP_mountain-climber_side'),
    'pallof-press': ('DHILIP_pallof-press_front', 'DHILIP_pallof-press_side'),
    'pike-pushup': ('DHILIP_pushup_front', 'DHILIP_pushup_side'),
    'plank': ('DHILIP_plank_front', 'DHILIP_plank_side'),
    'press': ('DHILIP_press_front', 'DHILIP_press_side'),
    'pushup': ('DHILIP_pushup_front', 'DHILIP_pushup_side'),
    'rdl': ('DHILIP_rdl_front', 'DHILIP_rdl_side'),
    'reverse-fly': ('DHILIP_row_front', 'DHILIP_row_side'),
    'reverse-lunge': ('DHILIP_lunge_front', 'DHILIP_lunge_side'),
    'row': ('DHILIP_row_front', 'DHILIP_row_side'),
    'russian-twist': ('DHILIP_russian-twist_front', 'DHILIP_russian-twist_side'),
    'shrug': ('DHILIP_rdl_front', 'DHILIP_rdl_side'),
    'side-plank': ('DHILIP_side-plank_front', 'DHILIP_side-plank_side'),
    'single-leg-bridge': ('DHILIP_single-leg-bridge_front', 'DHILIP_single-leg-bridge_side'),
    'single-leg-rdl': ('DHILIP_rdl_front', 'DHILIP_rdl_side'),
    'step-up': ('DHILIP_march_front', 'DHILIP_march_side'),
    'suitcase-hold': ('DHILIP_calf-raise_front', 'DHILIP_calf-raise_side'),
    'sumo-squat': ('DHILIP_sumo-squat_front', 'DHILIP_sumo-squat_side'),
    'superman-pull': ('DHILIP_superman_front', 'DHILIP_superman_side'),
    'thoracic-rotation': ('DHILIP_bird-dog_front', 'DHILIP_bird-dog_side'),
    'tricep-extension': ('DHILIP_tricep_front', 'DHILIP_tricep_side'),
    'tricep-kickback': ('DHILIP_tricep-kickback_front', 'DHILIP_tricep-kickback_side'),
    'wall-pushup': ('DHILIP_pushup_front', 'DHILIP_pushup_side'),
    'wall-sit': ('DHILIP_bodyweight-squat_front', 'DHILIP_bodyweight-squat_side'),
    'weighted-calf-raise': ('DHILIP_calf-raise_front', 'DHILIP_calf-raise_side'),
    'worlds-greatest-stretch': ('DHILIP_lunge_front', 'DHILIP_lunge_side')
}

BASE_URL = "https://raw.githubusercontent.com/yuhonas/free-exercise-db/main/exercises/"

def get_frames(folder_spec):
    if folder_spec.startswith('DHILIP_'):
        key = folder_spec.replace('DHILIP_', '')
        return DHILIP_ASSETS[key]

    f0 = os.path.join(CACHE_DIR, f"{folder_spec}_0.jpg")
    f1 = os.path.join(CACHE_DIR, f"{folder_spec}_1.jpg")
    for idx, path in [(0, f0), (1, f1)]:
        if not os.path.exists(path) or os.path.getsize(path) < 1000:
            url = f"{BASE_URL}{folder_spec}/{idx}.jpg"
            headers = {'User-Agent': 'Mozilla/5.0'}
            req = urllib.request.Request(url, headers=headers)
            with urllib.request.urlopen(req, timeout=30) as resp, open(path, 'wb') as f:
                f.write(resp.read())
    return [f0, f1]

def build_exercise_media(ex_id):
    front_spec, side_spec = EXERCISE_DUAL_MAP[ex_id]
    
    # Destination paths
    dual_mp4 = os.path.join(VIDEOS_DIR, f"{ex_id}.mp4")
    front_mp4 = os.path.join(VIDEOS_DIR, f"{ex_id}_front.mp4")
    side_mp4 = os.path.join(VIDEOS_DIR, f"{ex_id}_side.mp4")
    
    thumb0 = os.path.join(THUMBS_DIR, f"{ex_id}_0.jpg")
    thumb1 = os.path.join(THUMBS_DIR, f"{ex_id}_1.jpg")
    thumb_front0 = os.path.join(THUMBS_DIR, f"{ex_id}_front_0.jpg")
    thumb_front1 = os.path.join(THUMBS_DIR, f"{ex_id}_front_1.jpg")
    thumb_side0 = os.path.join(THUMBS_DIR, f"{ex_id}_side_0.jpg")
    thumb_side1 = os.path.join(THUMBS_DIR, f"{ex_id}_side_1.jpg")

    try:
        if front_spec == 'SPECIAL_MARCH':
            src = "/tmp/test_march.mp4"
            if os.path.exists(src):
                subprocess.run(["cp", src, front_mp4], check=True)
                subprocess.run(["cp", src, side_mp4], check=True)
                # Create dual side-by-side from src
                cmd_march_dual = [
                    "ffmpeg", "-y",
                    "-i", src, "-i", src,
                    "-filter_complex",
                    "[0:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1[v0]; "
                    "[1:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1[v1]; "
                    "[v0][v1]hstack=inputs=2[outv]",
                    "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
                    dual_mp4
                ]
                subprocess.run(cmd_march_dual, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
                subprocess.run(["ffmpeg", "-y", "-i", dual_mp4, "-ss", "00:00:00.3", "-vframes", "1", thumb0], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
                subprocess.run(["ffmpeg", "-y", "-i", dual_mp4, "-ss", "00:00:01.4", "-vframes", "1", thumb1], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
                subprocess.run(["cp", thumb0, thumb_front0], check=True)
                subprocess.run(["cp", thumb1, thumb_front1], check=True)
                subprocess.run(["cp", thumb0, thumb_side0], check=True)
                subprocess.run(["cp", thumb1, thumb_side1], check=True)
                return f"[OK] {ex_id}: Live marching dual & angles generated"

        front_frames = get_frames(front_spec)
        side_frames = get_frames(side_spec)
        f0, f1 = front_frames[0], front_frames[1]
        s0, s1 = side_frames[0], side_frames[1]

        # Copy single-angle thumbnails
        subprocess.run(["cp", f0, thumb_front0], check=True)
        subprocess.run(["cp", f1, thumb_front1], check=True)
        subprocess.run(["cp", s0, thumb_side0], check=True)
        subprocess.run(["cp", s1, thumb_side1], check=True)

        # 1. Dual-View Video (720x480 with Front left & Side right)
        cmd_dual = [
            "ffmpeg", "-y",
            "-loop", "1", "-t", "1.2", "-i", f0,
            "-loop", "1", "-t", "1.2", "-i", f1,
            "-loop", "1", "-t", "1.2", "-i", f0,
            "-loop", "1", "-t", "1.2", "-i", s0,
            "-loop", "1", "-t", "1.2", "-i", s1,
            "-loop", "1", "-t", "1.2", "-i", s0,
            "-filter_complex",
            "[0:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vf0]; "
            "[1:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vf1]; "
            "[2:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vf2]; "
            "[vf0][vf1]xfade=transition=fade:duration=0.4:offset=0.8[vfx0]; "
            "[vfx0][vf2]xfade=transition=fade:duration=0.4:offset=1.6[front_sync]; "
            "[3:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vs0]; "
            "[4:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vs1]; "
            "[5:v]scale=360:480:force_original_aspect_ratio=decrease,pad=360:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vs2]; "
            "[vs0][vs1]xfade=transition=fade:duration=0.4:offset=0.8[vsx0]; "
            "[vsx0][vs2]xfade=transition=fade:duration=0.4:offset=1.6[side_sync]; "
            "[front_sync][side_sync]hstack=inputs=2[outv]",
            "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
            dual_mp4
        ]
        subprocess.run(cmd_dual, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)

        # 2. Front Video (720x480)
        cmd_front = [
            "ffmpeg", "-y",
            "-loop", "1", "-t", "1.2", "-i", f0,
            "-loop", "1", "-t", "1.2", "-i", f1,
            "-loop", "1", "-t", "1.2", "-i", f0,
            "-filter_complex",
            "[0:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vf0]; "
            "[1:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vf1]; "
            "[2:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vf2]; "
            "[vf0][vf1]xfade=transition=fade:duration=0.4:offset=0.8[vfx0]; "
            "[vfx0][vf2]xfade=transition=fade:duration=0.4:offset=1.6[outv]",
            "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
            front_mp4
        ]
        subprocess.run(cmd_front, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)

        # 3. Side Video (720x480)
        cmd_side = [
            "ffmpeg", "-y",
            "-loop", "1", "-t", "1.2", "-i", s0,
            "-loop", "1", "-t", "1.2", "-i", s1,
            "-loop", "1", "-t", "1.2", "-i", s0,
            "-filter_complex",
            "[0:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vs0]; "
            "[1:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vs1]; "
            "[2:v]scale=720:480:force_original_aspect_ratio=decrease,pad=720:480:(ow-iw)/2:(oh-ih)/2:color=0x14151C,setsar=1,fps=30[vs2]; "
            "[vs0][vs1]xfade=transition=fade:duration=0.4:offset=0.8[vsx0]; "
            "[vsx0][vs2]xfade=transition=fade:duration=0.4:offset=1.6[outv]",
            "-map", "[outv]", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an",
            side_mp4
        ]
        subprocess.run(cmd_side, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)

        # Extract dual thumbnails for default player preview
        subprocess.run(["ffmpeg", "-y", "-i", dual_mp4, "-ss", "00:00:00.4", "-vframes", "1", thumb0], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
        subprocess.run(["ffmpeg", "-y", "-i", dual_mp4, "-ss", "00:00:01.3", "-vframes", "1", thumb1], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)

        return f"[OK] {ex_id}: Dual ({os.path.getsize(dual_mp4)/1024:.0f}KB), Front ({os.path.getsize(front_mp4)/1024:.0f}KB), Side ({os.path.getsize(side_mp4)/1024:.0f}KB)"
    except Exception as e:
        return f"[ERROR] {ex_id}: {e}"

def main():
    # This legacy mapping contains borrowed movements (for example band chest
    # press points to bench press). Do not regenerate assets from it until every
    # exercise has its own reviewed front and side source frames.
    borrowed = [
        ex_id for ex_id, (front, side) in EXERCISE_DUAL_MAP.items()
        if front != f'DHILIP_{ex_id}_front' or side != f'DHILIP_{ex_id}_side'
    ]
    for ex_id, (front, side) in EXERCISE_DUAL_MAP.items():
        for spec in (front, side):
            frames = DHILIP_ASSETS.get(spec.removeprefix('DHILIP_'), [])
            if not frames or any(ex_id.replace('-', '_') not in os.path.basename(path) for path in frames):
                borrowed.append(ex_id)
    if borrowed:
        raise RuntimeError(
            'Unsafe exercise remapping for: ' + ', '.join(sorted(borrowed)) +
            '. Use build_verified_exercise_media.py for the reviewed 12 assets.'
        )
    print(f"Generating Dual-Angle (Front & Side) videos for all {len(EXERCISE_DUAL_MAP)} catalog exercises...")
    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(build_exercise_media, sorted(EXERCISE_DUAL_MAP.keys())))
    
    for r in results:
        print(r)
    
    print("\nSynchronizing generated media to Android APK assets...")
    subprocess.run(f"cp {VIDEOS_DIR}/*.mp4 {ASSETS_VIDEOS_DIR}/", shell=True, check=True)
    subprocess.run(f"cp {THUMBS_DIR}/*.jpg {ASSETS_THUMBS_DIR}/", shell=True, check=True)
    print("Media successfully synchronized to Android assets!")

if __name__ == "__main__":
    main()
