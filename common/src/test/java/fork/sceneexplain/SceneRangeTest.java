package fork.sceneexplain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SceneRangeTest {
    private static void check(SceneRange range, int start, int end) {
        assertEquals(start, range.getStart());
        assertEquals(end, range.getEnd());
    }

    @Test
    public void startsWithLastTwentySeconds() {
        check(new SceneRange(600, 90), 70, 90);
    }

    @Test
    public void staysInsideVideoAtBothEdges() {
        check(new SceneRange(600, 5), 0, 5);
        check(new SceneRange(600, 0), 0, 1);
        check(new SceneRange(600, 9999), 580, 600);
        check(new SceneRange(0, 0), 0, 1);

        SceneRange range = new SceneRange(600, 595);
        range.moveEnd(60);
        check(range, 575, 600);
        range = new SceneRange(600, 30);
        range.moveStart(-60);
        check(range, 0, 30);
    }

    @Test
    public void endsNeverCross() {
        SceneRange range = new SceneRange(600, 90);
        range.moveStart(100);
        check(range, 89, 90);
        range = new SceneRange(600, 90);
        range.moveEnd(-100);
        check(range, 70, 71);
    }

    @Test
    public void slidesWhenLongerThanMax() {
        SceneRange range = new SceneRange(600, 300);
        range.moveStart(-150);
        check(range, 130, 250);
        range = new SceneRange(600, 300);
        range.moveEnd(150);
        check(range, 330, 450);
    }

    @Test
    public void formatsTime() {
        assertEquals("0:05", SceneRange.format(5));
        assertEquals("1:12", SceneRange.format(72));
        assertEquals("1:02:03", SceneRange.format(3723));
    }
}
