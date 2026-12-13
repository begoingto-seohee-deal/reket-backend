# 개발 환경 실행
docker compose -f docker-compose-dev.yml up -d

# 개발 환경 종료
docker compose -f docker-compose-dev.yml down

# 개발 환경 컨테이너 확인
docker compose -f docker-compose-dev.yml ps

# 개발 환경 로그 확인
docker compose -f docker-compose-dev.yml logs -f