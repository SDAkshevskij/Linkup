package io.linkup.app;

import android.database.sqlite.SQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.BitSet;
import java.util.Random;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentActivitySummaryTest {
    @Test public void totalsMatchAnIndependentBitmapOracle() throws Exception {
        ZoneId zone=ZoneId.of("Europe/Berlin");
        LocalDate day=LocalDate.of(2026,3,29); // 23-hour local day.
        long start=day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        int seconds=(int)((end-start)/1000);
        Random random=new Random(260304L);
        try (SQLiteDatabase db=SQLiteDatabase.create(null)) {
            db.execSQL("CREATE TABLE events(owner TEXT, start INTEGER, end INTEGER, payload TEXT)");
            for (int seed=0;seed<64;seed++) {
                db.delete("events",null,null);
                BitSet occupied=new BitSet(seconds);
                int count=0;
                for (int row=0;row<20;row++) {
                    int from=(row%2==0?0:seconds)+random.nextInt(50)-25;
                    int to=from+1+random.nextInt(50);
                    boolean local=row%5!=0;
                    String kind=row%7==0?"location":"app";
                    db.execSQL("INSERT INTO events VALUES(?,?,?,?)",new Object[]{local?"":"other",
                            start+from*1000L,start+to*1000L,"{\"kind\":\""+kind+"\",\"app\":\"private-fixture\"}"});
                    int first=Math.max(0,from), last=Math.min(seconds,to);
                    if (local && kind.equals("app") && first<last) {
                        occupied.set(first,last);
                        count++;
                    }
                }
                var summary=Collector.agentDaySummary(db,day,zone);
                assertEquals("trial "+seed,1000L*occupied.cardinality(),summary.getLong("recorded_app_ms"));
                assertEquals(count,summary.getInt("sessions"));
                assertFalse(summary.toString().contains("private-fixture"));
            }
        }
    }
}
