package com.bpl.orderapp.admin.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/** What is sent to the SMS gateway. The gateway is a stand-in: nothing leaves the computer. */
class DurbarSmsClientTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://sms.example.invalid");
    private final MockRestServiceServer gateway =
            MockRestServiceServer.bindTo(builder).build();
    private final DurbarSmsClient client = new DurbarSmsClient(builder.build(), "user-1", "pass-1");

    @Test
    void sendsTheFormFieldsTheGatewayExpects() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("userId", "user-1");
        form.add("password", "pass-1");
        form.add("smsText", "hello");
        form.add("commaSeperatedReceiverNumbers", "8801000000000");
        gateway.expect(requestTo("https://sms.example.invalid/httpapi/sendsms"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().formData(form))
                .andRespond(withSuccess(
                        "{\"isError\":false,\"insertedSmsIds\":\"77\",\"message\":\"ok\"}",
                        MediaType.APPLICATION_JSON));

        DurbarSmsClient.SmsSendResult result = client.send("8801000000000", "hello");

        assertThat(result).isEqualTo(new DurbarSmsClient.SmsSendResult(false, "77", "ok"));
        gateway.verify();
    }

    @Test
    void aGatewayErrorBecomesAFailureResultInsteadOfAnException() {
        gateway.expect(requestTo("https://sms.example.invalid/httpapi/sendsms")).andRespond(withServerError());

        DurbarSmsClient.SmsSendResult result = client.send("8801000000000", "hello");

        assertThat(result.isError()).isTrue();
        assertThat(result.message()).startsWith("Request to Durbar failed: ");
    }
}
