package com.deare.backend.api.trial.dto.request;

import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
public class TrialAnalyzeRequestDTO {

    public static final int MAX_IMAGES=3;
    public static final int MAX_TEXT_LENGTH=5000;

    @Size(max=MAX_IMAGES, message="이미지는 최대 3장까지 업로드할 수 있습니다.")
    private List<MultipartFile> images;

    @Size(max=MAX_TEXT_LENGTH, message="편지 내용은 최대 5000자까지 입력이 가능합니다.")
    private String text;

    public List<MultipartFile> nonEmptyImages(){
        if(images==null){
            return List.of();
        }
        return images.stream().filter(f->f!=null&& !f.isEmpty())
                .toList();
    }

    public boolean hasImages(){
        return !nonEmptyImages().isEmpty();
    }

    public boolean hasText(){
        return text!=null && !text.isBlank();
    }
}
