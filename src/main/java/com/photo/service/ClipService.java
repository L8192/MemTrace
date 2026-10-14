package com.photo.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class ClipService {

    /** 连接 3 秒、读 30 秒超时：CLIP 服务卡住时不会把后台索引线程永久挂死 */
    private final RestTemplate restTemplate = buildRestTemplate();

    private static RestTemplate buildRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(30000);
        return new RestTemplate(factory);
    }

    /** CLIP 服务地址；打包后可由环境变量 CLIP_SERVICE_URL 指向便携版服务 */
    @Value("${clip.service-url:http://127.0.0.1:8000}")
    private String baseUrl;

    /** 文本 → 512 维归一化向量 */
    @SuppressWarnings("unchecked")
    public float[] encodeText(String text) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("text", text);

            HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<Map> response = restTemplate.postForEntity(
                    baseUrl + "/encode_text", request, Map.class);

            List<Double> vector = (List<Double>) response.getBody().get("vector");
            return toFloatArray(vector);
        } catch (Exception e) {
            log.error("encodeText 失败: {}", text, e);
            return null;
        }
    }

    /**
     * 探测 CLIP 服务是否可以连接（只做 TCP 连接，不发请求）。
     * 后台索引队列用它决定这一轮要不要领取任务：服务没起来时暂缓，
     * 避免把整批照片的索引次数白白消耗掉、误判为失败。
     */
    public boolean isAvailable() {
        try {
            URI uri = URI.create(baseUrl);
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            int port = uri.getPort() > 0 ? uri.getPort() : 80;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), 500);
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** 图片 → 512 维归一化向量 */
    @SuppressWarnings("unchecked")
    public float[] encodeImage(File imageFile) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("file", new FileSystemResource(imageFile));

            HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<Map> response = restTemplate.postForEntity(
                    baseUrl + "/encode_image", request, Map.class);

            List<Double> vector = (List<Double>) response.getBody().get("vector");
            return toFloatArray(vector);
        } catch (Exception e) {
            log.error("encodeImage 失败: {}", imageFile.getName(), e);
            return null;
        }
    }

    private float[] toFloatArray(List<Double> list) {
        float[] arr = new float[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i).floatValue();
        }
        return arr;
    }
}