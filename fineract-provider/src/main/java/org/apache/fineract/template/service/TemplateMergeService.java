/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.template.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.security.KeyManagementException;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;

import org.apache.fineract.infrastructure.core.service.TenantEnv;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.template.domain.Template;
import org.apache.fineract.template.domain.TemplateFunctions;
import org.codehaus.jackson.map.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import com.github.mustachejava.DefaultMustacheFactory;
import com.github.mustachejava.Mustache;
import com.github.mustachejava.MustacheFactory;

@Service
public class TemplateMergeService {
	private final static Logger logger = LoggerFactory.getLogger(TemplateMergeService.class);
	

    /** Fills the template with the values of scopes, and calls Fineract with the login of the signed-in user. */
    public String compile(final Template template, final Map<String, Object> scopes) throws MalformedURLException, IOException {
        return compile(template, scopes, null);
    }

    /**
     * authToken: the login for calls to Fineract itself (Base64 of name:password), or null for the signed-in user's.
     * This object is shared by all calls, so whatever belongs to one call is handed on and never kept.
     */
    public String compile(final Template template, final Map<String, Object> scopes, final String authToken) throws MalformedURLException,
            IOException {
        scopes.put("static", new TemplateFunctions());
        
        final MustacheFactory mf = new DefaultMustacheFactory();
        final Mustache mustache = mf.compile(new StringReader(template.getText()), template.getName());

        addValuesOfMappers(template.getMappersAsMap(), scopes, authToken);

        expandMapArrays(scopes);

        final StringWriter stringWriter = new StringWriter();
        mustache.execute(stringWriter, scopes);

        return stringWriter.toString();
    }

	private void addValuesOfMappers(final Map<String, String> data, final Map<String, Object> scopes, final String authToken) {
        final MustacheFactory mf = new DefaultMustacheFactory();

        if (data != null) {
            for (final Map.Entry<String, String> entry : data.entrySet()) {
                final Mustache mappersMustache = mf.compile(new StringReader(entry.getValue()), "");
                final StringWriter stringWriter = new StringWriter();

                mappersMustache.execute(stringWriter, scopes);
                String url = stringWriter.toString();
                if (!url.startsWith("http")) {
                    url = scopes.get("BASE_URI") + url;
                }
                final boolean isFineract = url.startsWith(String.valueOf(scopes.get("BASE_URI")));
                try {
                    scopes.put(entry.getKey(), getMapFromUrl(url, loginFor(authToken), isFineract));
                } catch (final IOException e) {
                	logger.error("getCompiledMapFromMappers() failed", e);
                }
            }
        }
    }

    private static String loginFor(final String authToken) {
        if (authToken != null) { return authToken; }
        final Authentication user = SecurityContextHolder.getContext().getAuthentication();
        return Base64.getEncoder().encodeToString((user.getName() + ":" + user.getCredentials()).getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getMapFromUrl(final String url, final String login, final boolean isFineract) throws MalformedURLException, IOException {
        HttpURLConnection connection = getConnection(url, isFineract ? login : null);
        // a process for one company signs in wherever it is asked to: a template may name Fineract by another address
        if (!isFineract && !TenantEnv.process().isShared() && connection.getResponseCode() == HttpURLConnection.HTTP_UNAUTHORIZED) {
            connection = getConnection(url, login);
        }

        final String response = getStringFromInputStream(connection.getInputStream());
        HashMap<String, Object> result = new HashMap<>();
        if (connection.getContentType().equals("text/plain")) {
            result.put("src", response);
        } else {
            result = new ObjectMapper().readValue(response, HashMap.class);
        }
        return result;
    }

    /**
     * login: or null. It is sent as a header: Java's own Authenticator is one for the whole process, and Java goes on
     * using a login that worked for every later call to the same address.
     */
    private HttpURLConnection getConnection(final String url, final String login) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            if (login != null) {
                connection.setRequestProperty("Authorization", "Basic " + login);
                // it wins over a tenantIdentifier in the address, which a copied template may have from another company
                if (TenantEnv.process().isShared()) {
                    connection.setRequestProperty("Fineract-Platform-TenantId", ThreadLocalContextUtil.getTenant().getTenantIdentifier());
                }
            }
            TrustModifier.relaxHostChecking(connection);

            connection.setDoInput(true);

        } catch (IOException | KeyManagementException | NoSuchAlgorithmException | KeyStoreException e) {
        	logger.error("getConnection() failed, return null", e);
        }

        return connection;
    }

    // TODO Replace this with appropriate alternative available in Guava
    private static String getStringFromInputStream(final InputStream is) {
        BufferedReader br = null;
        final StringBuilder sb = new StringBuilder();

        String line;
        try {

            br = new BufferedReader(new InputStreamReader(is));
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }

        } catch (final IOException e) {
        	logger.error("getStringFromInputStream() failed", e);
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (final IOException e) {
                    e.printStackTrace();
                }
            }
        }

        return sb.toString();
    }
    
	@SuppressWarnings("unchecked")
	private void expandMapArrays(Object value) {
		if (value instanceof Map) {
			Map<String, Object> valueAsMap = (Map<String, Object>) value;
			//Map<String, Object> newValue = null;
			Map<String,Object> valueAsMap_second = new HashMap<>();
			for (Entry<String, Object> valueAsMapEntry : valueAsMap.entrySet()) {
				Object valueAsMapEntryValue = valueAsMapEntry.getValue();
				if (valueAsMapEntryValue instanceof Map) { // JSON Object
					expandMapArrays(valueAsMapEntryValue);
				} else if (valueAsMapEntryValue instanceof Iterable) { // JSON Array
					Iterable<Object> valueAsMapEntryValueIterable = (Iterable<Object>) valueAsMapEntryValue;
					String valueAsMapEntryKey = valueAsMapEntry.getKey();
					int i = 0;
					for (Object object : valueAsMapEntryValueIterable) {
						valueAsMap_second.put(valueAsMapEntryKey + "#" + i, object);
						++i;
						expandMapArrays(object);
						
					}
				}

			}
			valueAsMap.putAll(valueAsMap_second);

		}		
	}

}
