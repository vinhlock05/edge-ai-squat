import unittest

from compute_pck import Frame, evaluate, knee_angle, leg_length, side_indices


def frame(hip=(0.0, 0.0), knee=(0.0, 100.0), ankle=(0.0, 200.0), side="LEFT", clip="c", frame_id=1):
    return Frame(clip, frame_id, side, {"hip": hip, "knee": knee, "ankle": ankle})


class GeometryTest(unittest.TestCase):
    def test_leg_length_is_thigh_plus_shank_from_labels(self):
        self.assertAlmostEqual(leg_length(frame()), 200.0)

    def test_straight_leg_is_180_degrees(self):
        self.assertAlmostEqual(knee_angle((0, 0), (0, 100), (0, 200)), 180.0)
        self.assertAlmostEqual(knee_angle((0, 0), (0, 100), (100, 100)), 90.0)

    def test_side_maps_to_mediapipe_hip_knee_ankle(self):
        self.assertEqual(side_indices("LEFT"), {"hip": 23, "knee": 25, "ankle": 27})
        self.assertEqual(side_indices("RIGHT"), {"hip": 24, "knee": 26, "ankle": 28})


class EvaluateTest(unittest.TestCase):
    def test_joint_within_alpha_of_leg_length_is_correct(self):
        # Leg 200 px: alpha 0.05 -> 10 px, alpha 0.10 -> 20 px.
        labels = [frame()]
        preds = {("c", 1): {23: (0.0, 0.0), 25: (15.0, 100.0), 27: (0.0, 205.0)}}
        result = evaluate(labels, preds, alphas=(0.05, 0.10))
        self.assertEqual(result["joints"]["hip"]["correct"][0.05], 1)
        self.assertEqual(result["joints"]["knee"]["correct"][0.05], 0)
        self.assertEqual(result["joints"]["knee"]["correct"][0.10], 1)
        self.assertEqual(result["joints"]["ankle"]["correct"][0.05], 1)
        self.assertEqual(result["all"]["n"], 3)
        self.assertEqual(result["all"]["correct"][0.05], 2)

    def test_missing_prediction_counts_as_wrong_and_is_reported(self):
        labels = [frame()]
        preds = {("c", 1): {23: (0.0, 0.0), 25: (0.0, 100.0)}}
        result = evaluate(labels, preds, alphas=(0.10,))
        self.assertEqual(result["joints"]["ankle"]["n"], 1)
        self.assertEqual(result["joints"]["ankle"]["correct"][0.10], 0)
        self.assertEqual(result["joints"]["ankle"]["missing"], 1)
        self.assertIsNone(result["knee_angle"]["mean_abs_deg"])

    def test_frame_with_a_not_visible_joint_is_excluded_and_counted(self):
        hidden = Frame("c", 2, "LEFT", {"hip": (0.0, 0.0), "knee": (0.0, 100.0), "ankle": None})
        result = evaluate([frame(), hidden], {("c", 1): {23: (0, 0), 25: (0, 100), 27: (0, 200)}}, alphas=(0.10,))
        self.assertEqual(result["frames_used"], 1)
        self.assertEqual(result["frames_excluded_not_visible"], 1)

    def test_frame_without_any_pose_is_wrong_for_every_joint(self):
        result = evaluate([frame()], {}, alphas=(0.10,))
        self.assertEqual(result["all"]["correct"][0.10], 0)
        self.assertEqual(result["all"]["missing"], 3)
        self.assertEqual(result["frames_no_pose"], 1)

    def test_knee_angle_error_uses_label_angle_as_reference(self):
        labels = [frame()]
        preds = {("c", 1): {23: (0.0, 0.0), 25: (0.0, 100.0), 27: (100.0, 100.0)}}
        result = evaluate(labels, preds, alphas=(0.10,))
        self.assertAlmostEqual(result["knee_angle"]["mean_abs_deg"], 90.0)
        self.assertEqual(result["knee_angle"]["n"], 1)

    def test_counts_frames_where_the_other_leg_matches_the_labels_better(self):
        # Post-hoc (not in the 14/12 rules): left/right swap of the predicted leg.
        labels = [frame(side="LEFT")]
        preds = {("c", 1): {23: (50.0, 0.0), 25: (50.0, 100.0), 27: (50.0, 200.0),
                            24: (0.0, 0.0), 26: (0.0, 100.0), 28: (0.0, 200.0)}}
        result = evaluate(labels, preds, alphas=(0.10,))
        self.assertEqual(result["other_side_closer"], {"n": 1, "frames": 1})


if __name__ == "__main__":
    unittest.main()
