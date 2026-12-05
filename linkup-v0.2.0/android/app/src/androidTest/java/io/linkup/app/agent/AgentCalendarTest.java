package io.linkup.app.agent;

import android.Manifest;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.CalendarContract;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.phoneuse.phone.AndroidCalendarSource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentCalendarTest {
    @Test public void readsARealCalendarInstanceWithoutReturningLocationOrProviderId() {
        Context context=ApplicationProvider.getApplicationContext();
        var automation=InstrumentationRegistry.getInstrumentation().getUiAutomation();
        String permission=Manifest.permission.READ_CALENDAR;
        if (context.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED) {
            automation.grantRuntimePermission(context.getPackageName(),permission);
        }
        String account="linkup-fixture-"+UUID.randomUUID();
        Uri fixtureCalendar=null;
        var resolver=context.getContentResolver();
        var start=LocalDateTime.of(2040,3,20,10,0);
        try {
            automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CALENDAR);
            try {
                ContentValues calendar=new ContentValues();
                calendar.put(CalendarContract.Calendars.ACCOUNT_NAME,account);
                calendar.put(CalendarContract.Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL);
                calendar.put(CalendarContract.Calendars.NAME,account);
                calendar.put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,account);
                calendar.put(CalendarContract.Calendars.OWNER_ACCOUNT,account);
                calendar.put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,CalendarContract.Calendars.CAL_ACCESS_OWNER);
                calendar.put(CalendarContract.Calendars.VISIBLE,1);
                calendar.put(CalendarContract.Calendars.SYNC_EVENTS,1);
                fixtureCalendar=resolver.insert(syncAdapter(CalendarContract.Calendars.CONTENT_URI,account),calendar);
                assertNotNull(fixtureCalendar);
                ContentValues event=new ContentValues();
                event.put(CalendarContract.Events.CALENDAR_ID,ContentUris.parseId(fixtureCalendar));
                event.put(CalendarContract.Events.TITLE,account);
                event.put(CalendarContract.Events.EVENT_LOCATION,"Synthetic location");
                event.put(CalendarContract.Events.EVENT_TIMEZONE,"UTC");
                event.put(CalendarContract.Events.DTSTART,start.toInstant(ZoneOffset.UTC).toEpochMilli());
                event.put(CalendarContract.Events.DTEND,start.plusHours(1).toInstant(ZoneOffset.UTC).toEpochMilli());
                assertNotNull(resolver.insert(CalendarContract.Events.CONTENT_URI,event));
            } finally {
                automation.dropShellPermissionIdentity();
            }
            var source=new AndroidCalendarSource(context,()->ZoneOffset.UTC,true);
            assertTrue(source.canRead());
            assertFalse(source.canWrite());
            var matching=source.events(start.minusHours(1),start.plusHours(2)).stream()
                    .filter(event->event.getTitle().equals(account)).findFirst().orElseThrow();
            assertEquals(start,matching.getStart());
            assertEquals(start.plusHours(1),matching.getEnd());
            assertEquals(0,matching.getId());
            assertNull(matching.getLocation());
            assertNull(source.insert("Synthetic write",start,start.plusHours(1),null,null,false));
        } finally {
            if (fixtureCalendar!=null) {
                automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CALENDAR);
                try { resolver.delete(syncAdapter(fixtureCalendar,account),null,null); }
                finally { automation.dropShellPermissionIdentity(); }
            }
        }
    }

    private static Uri syncAdapter(Uri uri,String account) {
        return uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME,account)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL).build();
    }
}
