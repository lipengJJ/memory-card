import unittest
from selection_lab.pipeline import content_reasons, rank_and_select


def photo(id, score, hash='0', day='2026-12-01', reasons=None):
    return dict(id=id,nima=score,filter_reasons=reasons or [],group_day=day,aspect=1.5,
                quality={'brightness':120},dhash=hash,content_sha256=id)


class SelectionLabTest(unittest.TestCase):
    def test_content_filter_uses_visual_text_signals_after_rename(self):
        self.assertTrue(content_reasons('plain_photo.jpg', {'status_time':True}, 1080, 2376))
        self.assertTrue(content_reasons('plain_photo.jpg', {'text_area':.3,'characters':300}, 900, 1200))
        self.assertFalse(content_reasons('portrait.jpg', {'text_area':.02,'characters':20,'ui_word_count':1}, 900, 1200))

    def test_choose_best_of_similar_set_instead_of_first_seen(self):
        rows=rank_and_select([photo('first',5.3),photo('best',6.1),photo('other',5.7,hash='ffffffffffffffff')])
        by_id={r['id']:r for r in rows}
        self.assertTrue(by_id['best']['selected'])
        self.assertEqual('best',by_id['first']['duplicate_of'])
        self.assertTrue(by_id['other']['selected'])

    def test_content_rejection_precedes_aesthetic_score(self):
        self.assertFalse(rank_and_select([photo('screenshot',9,reasons=['screenshot'])])[0]['selected'])

    def test_no_seven_photo_cap_and_unknown_days_not_merged(self):
        rows=rank_and_select([photo(str(i),6,day='unknown:'+str(i)) for i in range(20)])
        self.assertEqual(20,sum(row['selected'] for row in rows))


if __name__=='__main__': unittest.main()
