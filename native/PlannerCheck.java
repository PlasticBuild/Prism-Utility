import com.plasticbuild.prism.Planner;
import java.util.Arrays;
import java.util.Random;

public class PlannerCheck {
    public static void main(String[] args) {
        var actual = Planner.plan(1920,1080,30,60_000L,10_240L,8000,128,1,0,true,true,0);
        System.out.println(Arrays.toString(actual));
        if (actual[0] != 2 || actual[1] < 1220 || actual[1] > 1240 || actual[4] > 10240) {
            throw new AssertionError("Budget not applied");
        }
        if (Planner.plan(1080,1920,60,4000,0,5000,0,2,1,true,false,1)[0] != 1) {
            throw new AssertionError("Copy not selected");
        }
        Random random = new Random(3456);
        for (int n = 0; n < 500; n++) {
            var sizes = new long[n];
            for (int i = 0; i < n; i++) sizes[i] = random.nextInt(20)-2;
            var snapshot = sizes.clone();
            var sorted = Planner.order(sizes, true);
            var plain = Planner.order(sizes, false);
            if (!Arrays.equals(snapshot,sizes) || plain.length!=n || sorted.length!=n) throw new AssertionError();
            boolean[] taken = new boolean[n];
            for(int i=0; i<n; i++) {
                int j = sorted[i];
                if (plain[i]!=i || taken[j]) throw new AssertionError();
                taken[j] = true;
                if(i>0) {
                    int prev = sorted[i-1];
                    long a = sizes[prev] < 0 ? Long.MAX_VALUE : sizes[prev];
                    long b = sizes[j] < 0 ? Long.MAX_VALUE : sizes[j];
                    if (a>b || (a==b && prev>j)) throw new AssertionError();
                }
            }
        }
        System.out.println("JNI checks passed");
    }
}
