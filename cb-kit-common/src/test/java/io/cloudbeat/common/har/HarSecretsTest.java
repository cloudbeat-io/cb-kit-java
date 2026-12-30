package io.cloudbeat.common.har;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.cloudbeat.common.har.model.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class HarSecretsTest {
    @Test
    void masksSecretsAndKeepsTheRest() throws Exception {
        final HarEntry entry = new HarEntry();
        final HarRequest request = entry.getRequest();
        request.setUrl("http://shop/api/save?id=7&access_token=topsecret");
        request.setHeaders(Arrays.asList(new HarHeader("Authorization", "Bearer topsecret"), new HarHeader("cookie", "a=topsecret"),
                new HarHeader("X-Api-Key", "topsecret"), new HarHeader("Referer", "http://shop/?token=topsecret&page=2")));
        final HarCookie cookie = new HarCookie();
        cookie.setName("JSESSIONID");
        cookie.setValue("topsecret");
        request.setCookies(new ArrayList<>(Arrays.asList(cookie)));
        final HarPostData postData = new HarPostData();
        postData.setParams(Arrays.asList(new HarPostDataParam("form:password", "topsecret"), new HarPostDataParam("user", "ann")));
        postData.setText("{\"user\":\"ann\",\"newPassword\" : \"top\\\"secret\",\"pwd\":12345}");
        request.setPostData(postData);
        final HarLog harLog = new HarLog();
        harLog.getEntries().add(entry);

        HarSecrets.mask(harLog);

        final String json = new ObjectMapper().writeValueAsString(harLog);
        assertFalse(json.contains("secret"), json);
        assertFalse(json.contains("12345"), json);
        assertEquals("http://shop/api/save?id=7&access_token=***", request.getUrl());
        assertEquals("http://shop/?token=***&page=2", request.getHeaders().get(3).getValue());
        assertEquals("ann", postData.getParams().get(1).getValue());
        assertEquals("{\"user\":\"ann\",\"newPassword\" : \"***\",\"pwd\":\"***\"}", postData.getText());
        assertEquals("JSESSIONID", cookie.getName());
    }

    @Test
    void leavesTextWithoutSecretsAlone() {
        for (final String text : new String[] { "a=1&b=2", "{\"name\":\"secretary\"}", "http://shop/password/reset?lang=en", "" })
            assertEquals(text, HarSecrets.maskText(text));
    }
}
