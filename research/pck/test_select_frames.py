import unittest

from select_frames import CLIPS, evenly_spaced


class EvenlySpacedTest(unittest.TestCase):
    def test_spreads_over_middle_ninety_percent(self):
        ids = evenly_spaced(101, 5)
        self.assertEqual(ids, [5, 28, 50, 72, 95])

    def test_is_deterministic_and_distinct(self):
        first = evenly_spaced(809, 25)
        self.assertEqual(first, evenly_spaced(809, 25))
        self.assertEqual(len(set(first)), 25)
        self.assertEqual(first, sorted(first))

    def test_rejects_clip_shorter_than_picks(self):
        with self.assertRaises(ValueError):
            evenly_spaced(10, 20)

    def test_plan_has_150_frames(self):
        self.assertEqual(sum(picks for _, _, picks, _ in CLIPS), 150)


if __name__ == "__main__":
    unittest.main()
